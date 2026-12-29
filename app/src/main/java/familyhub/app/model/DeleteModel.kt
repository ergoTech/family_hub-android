package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AccountModule
import kotlinx.coroutines.CancellationException

/** Why «Delete everything» did not finish: a module of the family failed, and the family is still there. */
sealed interface DeleteFailure {
    val id: String

    /** The family's module with this [id], when its list has it. */
    val module: AccountModule?

    /** The module's name for the person, in [language]: as the family's list names it, else its id. */
    fun name(language: String): String = module?.displayName(language) ?: id

    /** The module did not answer or refused to erase the family's data. */
    data class Upstream(override val id: String, override val module: AccountModule? = null) : DeleteFailure

    /** The module is not installed (any more) but may still hold the family's data (`reason` `not_deployed`). */
    data class NotDeployed(override val id: String, override val module: AccountModule? = null) : DeleteFailure
}

/**
 * F12's logic: «Delete everything». The owner types the family's name; the hub asks every module to erase the family's
 * data (a module that fails keeps the family until a retry works), then deletes the family (`DeleteModel` of
 * `fh:ios/FamilyHub/UI/Family/DeleteView.swift`, family-hub v1.11.0). Read and changed on the main thread; Compose
 * observes its fields.
 */
@Stable
class DeleteModel(private val hub: ActiveHub, family: FamilyModel) {
    /** The family the page shows; the page sets the tab's own, which a rotation makes again. */
    var family: FamilyModel by mutableStateOf(family)

    /** What the owner typed in the name field. */
    var typed: String by mutableStateOf("")

    var busy: Boolean by mutableStateOf(false)
        private set

    /** A module failed: shown in a card, and the button says «Retry». */
    var failure: DeleteFailure? by mutableStateOf(null)
        private set

    /** Another refusal, or what failed on the way (the step-up's key): the page's alert says it. */
    var error: Throwable? by mutableStateOf(null)

    /** Called when the family is gone, with the ids of its people (the app forgets their keys and shows the farewell). */
    var onDeleted: (suspend (people: List<String>) -> Unit)? = null

    /** The family's name: the account's, else the person's. */
    val familyName: String get() = family.account?.name ?: hub.me?.account?.name.orEmpty()

    /** The typed name equals the family's (the spaces around it do not count; the case does). */
    val matches: Boolean get() = familyName.isNotEmpty() && typed.trim() == familyName

    /** The modules that erase the family's data: the enabled ones. */
    val modules: List<AccountModule> get() = family.account?.modules.orEmpty().filter { it.enabled }

    val isRetry: Boolean get() = failure != null

    /** [delete] in the app's scope: a rotation or leaving the page must not drop the answer that ends the family. */
    fun submit() {
        hub.launch { delete() }
    }

    /**
     * Deletes the family (the owner's step-up first). `502 upstream` names the module that failed, or says it is not
     * installed. Cancelling the step-up changes nothing.
     */
    suspend fun delete() {
        if (!matches || busy) return
        busy = true
        failure = null
        error = null
        val confirm = typed.trim()
        // Taken now, and once more after the answer: a page that is made again while the hub works (a rotation) may have a
        // family that is not read yet, and the family of a slow read may come only then.
        val people = members()
        var gone = false
        try {
            try {
                hub.call(stepUp = hub.text(R.string.stepup_action_delete_all)) {
                    it.deleteAccount(confirm)
                    gone = true
                }
            } catch (e: ActionDroppedException) {
                // Another hub is in front by now: the family is gone all the same, and this device still has to forget it.
                if (!gone) throw e
            }
            onDeleted?.invoke((people + members()).distinct())
        } catch (_: ActionDroppedException) {
            // Cancelled, or no longer wanted: nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            if (e.code == HubErrorCode.Upstream) {
                val id = e.module.orEmpty()
                val module = modules.firstOrNull { it.id == id }
                failure = if (e.reason == NOT_DEPLOYED) DeleteFailure.NotDeployed(id, module) else DeleteFailure.Upstream(id, module)
            } else {
                error = e
            }
        } catch (e: Exception) {
            error = e
        } finally {
            busy = false
        }
    }

    private fun members(): List<String> = family.account?.members.orEmpty().map { it.id }

    private companion object {
        const val NOT_DEPLOYED = "not_deployed"
    }
}
