package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryLinkInfo
import kotlinx.coroutines.CancellationException

/**
 * F4's logic: «Restore access» for one person (`RecoveryModel` of `fh:ios/FamilyHub/UI/Family/RecoveryView.swift`,
 * family-hub v1.11.0; gatekeeper `RecoverySheet`): the consequences first, then the link (shown once), then «Revoke».
 * Two routes: the family's own (an owner, for a person of the family) and the hub's (the superadmin, for an owner of any
 * family). Both take an empty body; issuing needs a step-up. Read and changed on the main thread; Compose observes its
 * fields.
 *
 * The link is in [phase] and nowhere else: it is never read again, never stored, never logged
 * ([CreatedRecoveryLink.toString] leaves it out).
 */
@Stable
class RecoveryModel(
    private val hub: ActiveHub,
    val person: PersonRef,
    val route: Route = Route.Family,
    live: RecoveryLinkInfo? = null,
) {
    /** Whose route: [Family] is `/api/account/members/{id}/recovery`, [Hub] is `/api/admin/owners/{id}/recovery`. */
    enum class Route { Family, Hub }

    sealed interface Phase {
        data object Explain : Phase

        /** The link is made and on screen; its URL is never read again. */
        data class Link(val link: CreatedRecoveryLink) : Phase
    }

    /** What the page last did, for the message once it closes. */
    enum class Outcome { Revoked, Gone }

    /** The person's live link, if any: a new one replaces it. */
    var live: RecoveryLinkInfo? by mutableStateOf(live)
        private set

    var phase: Phase by mutableStateOf(Phase.Explain)
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    /** Under the button: `recovery_refused` and any other refusal. A refusal is never retried. */
    var error: HubError? by mutableStateOf(null)
        private set

    /** The person is gone (`404`), or the link was revoked: the page closes and the list is read again. */
    var finished: Boolean by mutableStateOf(false)
        private set

    var outcome: Outcome? by mutableStateOf(null)
        private set

    /** The error that no retry fixes: the chain does not allow it. */
    val refused: Boolean get() = error?.code == HubErrorCode.RecoveryRefused

    /** [create] in the app's scope: a rotation or leaving the page must not drop the answer that holds the link. */
    fun submitCreate() {
        hub.launch { create() }
    }

    /** [revoke] in the app's scope, as [submitCreate]. */
    fun submitRevoke() {
        hub.launch { revoke() }
    }

    /** Makes the link (a new one replaces any older one). */
    suspend fun create() {
        if (busy) return
        busy = true
        error = null
        try {
            val link = hub.call(stepUp = hub.text(R.string.stepup_action_recovery, person.name)) { api ->
                when (route) {
                    Route.Family -> api.createMemberRecovery(person.id)
                    Route.Hub -> api.createOwnerRecovery(person.id)
                }
            }
            phase = Phase.Link(link)
        } catch (_: ActionDroppedException) {
            // Cancelled, or no longer wanted: the page stays as it was.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            if (e.code == HubErrorCode.NotFound) {
                outcome = Outcome.Gone
                finished = true
            }
            error = e
        } catch (_: Exception) {
            error = HubError(HubErrorCode.Other("unknown"))
        } finally {
            busy = false
        }
    }

    /** Withdraws the live link. `404` counts as done (used, expired or gone meanwhile), as on the web. */
    suspend fun revoke() {
        if (busy) return
        busy = true
        error = null
        try {
            hub.call { api ->
                when (route) {
                    Route.Family -> api.deleteMemberRecovery(person.id)
                    Route.Hub -> api.deleteOwnerRecovery(person.id)
                }
            }
            done()
        } catch (_: ActionDroppedException) {
            // No longer wanted.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            if (e.code == HubErrorCode.NotFound) done() else error = e
        } catch (_: Exception) {
            error = HubError(HubErrorCode.Other("unknown"))
        } finally {
            busy = false
        }
    }

    private fun done() {
        live = null
        outcome = Outcome.Revoked
        finished = true
    }
}
