package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminAccountCreated
import familyhub.hubkit.models.AdminOwner
import familyhub.hubkit.models.JobState
import kotlinx.coroutines.CancellationException

// The logic of A2, A3 and A4, the sheets of `fh:ios/FamilyHub/UI/Admin/AdminFamilies.swift` (family-hub v1.16.0), which
// are pages here. Each is kept by [ActiveHub.kept] while its page is up, so a rotation drops neither a request nor the
// one-time link. Read and changed on the main thread; Compose observes their fields.

/** One write at a time, in the app's scope; what failed is in [error], and a dropped action says nothing. */
@Stable
abstract class AdminPageModel(protected val hub: ActiveHub) {
    var busy: Boolean by mutableStateOf(false)
        private set

    /** For the alert; the page clears it. */
    var error: Throwable? by mutableStateOf(null)

    protected fun act(body: suspend () -> Unit) {
        // A second tap or the keyboard's Done would send the write twice.
        if (busy) return
        busy = true
        hub.launch {
            try {
                body()
            } catch (_: ActionDroppedException) {
                // Cancelled, or no longer wanted.
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                busy = false
            }
        }
    }
}

/** A2: the family's name and its owner's, then the owner's one-time invite, held in [created] and nowhere else. */
class CreateFamilyModel(hub: ActiveHub, private val store: AdminStore) : AdminPageModel(hub) {
    var name: String by mutableStateOf("")
        private set

    var owner: String by mutableStateOf("")
        private set

    var nameMissing: Boolean by mutableStateOf(false)
        private set

    var ownerMissing: Boolean by mutableStateOf(false)
        private set

    var created: AdminAccountCreated? by mutableStateOf(null)
        private set

    /** The owner's name the invite was made for. */
    var madeFor: String = ""
        private set

    /** The page must not be left by «back»: the answer on its way, or on screen, holds a link that is never read again. */
    val locked: Boolean get() = busy || created != null

    fun editName(value: String) {
        name = value.takeCharacters(MAX_LENGTH)
        nameMissing = false
    }

    fun editOwner(value: String) {
        owner = value.takeCharacters(MAX_LENGTH)
        ownerMissing = false
    }

    fun submit() {
        val familyName = name.trim()
        val ownerName = owner.trim()
        nameMissing = familyName.isEmpty()
        ownerMissing = ownerName.isEmpty()
        if (nameMissing || ownerMissing || created != null) return
        act {
            created = store.createFamily(familyName, ownerName)
            madeFor = ownerName
        }
    }

    companion object {
        const val MAX_LENGTH = 40
    }
}

/** A3: a family, deleted only with its name typed, and the recovery links of its owners. */
class FamilySheetModel(hub: ActiveHub, private val store: AdminStore, val accountId: String) : AdminPageModel(hub) {
    var typed: String by mutableStateOf("")

    /** The deletion is on its way: a revocation keeps the page busy too, but is not the delete button's to show. */
    var deleting: Boolean by mutableStateOf(false)
        private set

    val account: AdminAccount? get() = store.accounts?.firstOrNull { it.id == accountId }

    fun matches(account: AdminAccount): Boolean = typed.trim() == account.name

    fun delete(account: AdminAccount) {
        if (!matches(account)) return
        act {
            deleting = true
            try {
                store.deleteFamily(account, typed.trim())
                store.say(AdminStore.Flash.FamilyDeleted(account.name))
            } finally {
                deleting = false
            }
        }
    }

    fun revoke(owner: AdminOwner) = act {
        store.withdrawRecovery(owner)
        store.say(AdminStore.Flash.RecoveryRevoked)
    }
}

/** A4: erases the kept data of a module that is not installed, then shows the job that does it. */
class KeptSheetModel(hub: ActiveHub, private val store: AdminStore, val moduleId: String) : AdminPageModel(hub) {
    var typed: String by mutableStateOf("")

    var job: JobModel? by mutableStateOf(null)
        private set

    /** Nothing was kept any more, so there is no job: the page closes. */
    var finished: Boolean by mutableStateOf(false)
        private set

    val matches: Boolean get() = typed.trim() == moduleId

    val succeeded: Boolean get() = job?.job?.state == JobState.Succeeded

    fun wipe() {
        if (!matches || job != null) return
        act {
            val started = store.wipeKept(moduleId, typed.trim())
            if (started == null) {
                store.jobEnded()
                store.say(AdminStore.Flash.KeptWiped(moduleId))
                finished = true
            } else {
                job = JobModel(started).also { it.onEnd = { store.jobEnded() } }
            }
        }
    }

    /** The page is left: a job still running is not read any more, so what it changed so far is. */
    fun leave() {
        if (job?.job?.isDone == false) hub.launch { store.jobEnded() }
    }
}
