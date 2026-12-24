package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.SelfDelete
import kotlinx.coroutines.CancellationException

/**
 * «Delete my account»: the person deletes themselves (`DELETE /api/me`; `gk:docs/NATIVE.md`, "Deleting your own
 * account"). Their passkeys, sessions and connections on this hub go; the family and its data stay. The page's logic:
 * the hub's word on whether it may be done, the name to type, the step-up and the call, and the 409 that can arrive in
 * answer (`LeaveModel` of `fh:ios/FamilyHub/UI/Family/LeaveView.swift`, family-hub v1.17.1). Read and changed on the
 * main thread; Compose observes its fields.
 */
@Stable
class LeaveModel(private val hub: ActiveHub, family: FamilyModel) {
    /** The family the page shows; the page sets the tab's own, which a rotation makes again. */
    var family: FamilyModel by mutableStateOf(family)

    /** What the person typed in the name field. */
    var typed: String by mutableStateOf("")

    var busy: Boolean by mutableStateOf(false)
        private set

    /** A refusal the hub answered to the deletion since the account was read; it replaces what the account said. */
    private var refused: SelfDelete? by mutableStateOf(null)

    /** Another refusal, or what failed on the way (the step-up's key): the page's alert says it. */
    var error: Throwable? by mutableStateOf(null)

    /** Called when the person is gone (the app forgets the hub and shows the farewell). Set by the page. */
    var onLeft: (suspend () -> Unit)? = null

    /** What the hub says about the person deleting themselves now; null when it does not offer it, or is not read yet. */
    val state: SelfDelete? get() = refused ?: family.account?.selfDelete

    /** False once the account was read and the hub does not offer it (any more): the page has nothing to show. */
    val isOffered: Boolean get() = family.account == null || state != null

    /** The [ActiveHub.refreshEpoch] [read] last ran for. */
    private var epoch: Int? = null

    /**
     * Reads the account when the page has none, and again when the app comes back to the page ([epoch]): what was refused
     * then may be allowed now (another owner joined).
     */
    suspend fun read(epoch: Int) {
        if (this.epoch != null && this.epoch != epoch) refused = null
        this.epoch = epoch
        // Not while the hub deletes the account: the session may be gone before the answer is here.
        if (!busy) family.loadOnce(epoch)
    }

    val familyName: String get() = family.title

    /** The person's own name: what the hub wants typed. */
    val name: String get() = hub.me?.person?.name.orEmpty()

    /** The typed name equals the person's (the spaces around it do not count; the case does, as on the hub). */
    val matches: Boolean get() = name.isNotEmpty() && typed.trim() == name

    /** The last owner may delete the whole family instead. */
    val offersDeleteAll: Boolean get() = state == SelfDelete.LastOwner && hub.isOwner

    /** [leave] in the app's scope: a rotation or leaving the page must not drop the answer that ends the account. */
    fun submit() {
        hub.launch { leave() }
    }

    /**
     * Deletes the person's account (their step-up first). A 409 turns the page into the refusal's explanation.
     * Cancelling the step-up changes nothing.
     */
    suspend fun leave() {
        if (state != SelfDelete.Allowed || !matches || busy) return
        busy = true
        error = null
        val confirm = typed.trim()
        var gone = false
        try {
            try {
                hub.call(stepUp = hub.text(R.string.stepup_action_leave)) {
                    it.deleteMe(confirm)
                    gone = true
                }
            } catch (e: ActionDroppedException) {
                // Another hub is in front by now: the account is gone all the same, and this device still has to forget it.
                if (!gone) throw e
            }
            onLeft?.invoke()
        } catch (_: ActionDroppedException) {
            // Cancelled, or no longer wanted: nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            when (e.code) {
                HubErrorCode.LastOwner -> refuse(SelfDelete.LastOwner)
                HubErrorCode.Superadmin -> refuse(SelfDelete.Superadmin)
                else -> error = e
            }
        } catch (e: Exception) {
            error = e
        } finally {
            busy = false
        }
    }

    /** The page explains the refusal at once; the account is read again behind it, and nothing waits for that. */
    private fun refuse(state: SelfDelete) {
        refused = state
        hub.launch { family.load() }
    }
}
