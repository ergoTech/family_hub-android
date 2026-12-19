package familyhub.app.model

import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * F5 and F6's logic: the person's passkeys, adding one, and the device links that wait (`PasskeysModel` of
 * `fh:ios/FamilyHub/UI/Family/PasskeysModel.swift`, family-hub v1.11.0; `gk:docs/NATIVE.md` v0.9.0, "Device links").
 * Every call goes through the active hub's [ActiveHub.call]. Read and changed on the main thread; Compose observes its
 * fields.
 *
 * The lists are not in the hub's snapshot yet (iOS keeps them there): they are empty until the first read.
 */
@Stable
class PasskeysModel(private val hub: ActiveHub) {
    /** The person's passkeys; null until the first read answered. */
    var passkeys: List<Passkey>? by mutableStateOf(null)
        private set

    /** The device links that wait to be opened; read only on a hub that offers them ([offersDeviceLinks]). */
    var deviceLinks: List<DeviceLink> by mutableStateOf(emptyList())
        private set

    /** What the hub refused, for the alert. */
    var error: Throwable? by mutableStateOf(null)
        private set

    /** A failure of the ceremony in the person's words (not a hub error): «This device already has a passkey.» */
    @get:StringRes
    var message: Int? by mutableStateOf(null)
        private set

    /** The first read failed: shown in place of the list. */
    var loadError: Throwable? by mutableStateOf(null)
        private set

    var adding: Boolean by mutableStateOf(false)
        private set

    /** What the last action said once its page closed, for the list's snackbar; [consumeFlash] takes it. */
    var flash: Flash? by mutableStateOf(null)
        private set

    enum class Flash(@StringRes val text: Int) {
        Added(R.string.passkeys_added),
        Saved(R.string.common_saved),
        Removed(R.string.passkeys_removed),
        LinkRevoked(R.string.device_link_revoked),
    }

    /** The list showed [shown]: it is not shown again. */
    fun consumeFlash(shown: Flash) {
        if (flash == shown) flash = null
    }

    /** Says [what] on the list, whatever page it comes from. */
    fun say(what: Flash) {
        flash = what
    }

    /** The hub offers «Connect a device» (`gatekeeper.device_links` of discovery). */
    val offersDeviceLinks: Boolean get() = hub.document?.gatekeeper?.deviceLinks ?: false

    fun clearError() {
        error = null
    }

    fun clearMessage() {
        message = null
    }

    /**
     * Reads the passkeys, then the device links. A failed first read of the passkeys shows its error in place of the
     * list; a later one leaves what is shown. The links are read quietly (`try?`).
     */
    suspend fun load() {
        try {
            val fresh = hub.call { it.passkeys() }
            if (fresh != passkeys) passkeys = fresh
            loadError = null
        } catch (_: ActionDroppedException) {
            // The answer is not for this session or hub any more: nothing to show or say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (passkeys == null) loadError = e
        }
        if (offersDeviceLinks) readLinks()
    }

    private suspend fun readLinks() {
        try {
            val links = hub.call { it.deviceLinks() }
            if (links != deviceLinks) deviceLinks = links
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed read leaves the list as it is.
        }
    }

    // Adding

    /** [add] in the app's scope: a rotation or leaving the page must not drop a key the hub is about to take. */
    fun submitAdd() {
        hub.launch { add() }
    }

    /**
     * «Add a passkey»: step-up, `me/passkeys/begin`, the owner's prompt, `me/passkeys/finish` (a step-up again if the
     * window ran out). Cancelling the prompt says nothing; a key this device already holds says
     * [R.string.passkeys_exists]. Returns true when a passkey was added.
     */
    suspend fun add(): Boolean {
        if (adding) return false
        adding = true
        error = null
        message = null
        try {
            val action = hub.text(R.string.stepup_action_passkey_add)
            val options = hub.call(stepUp = action) { it.passkeyBegin() }
            // Discovery read in this run only (`passkeyBegin` went through `call`, which waits for it): never the
            // snapshot's.
            val authenticator = hub.authenticator() ?: throw PasskeyException(PasskeyError.INVALID_RELYING_PARTY)
            SignInCoordinator.addKey(
                authenticator, options, hub.text(R.string.ios_reason_register, hub.saved.origin), hub.keyContext,
            ) { credential, attempt ->
                // No sign-in again here: the new session would send a credential the old session's ceremony made, and
                // the sign-in itself prefers the newest (this pending) key.
                hub.call(stepUp = action, signInAgain = false) { api ->
                    attempt.mayHaveReachedHub = true
                    try {
                        api.passkeyFinish(credential, null)
                    } catch (e: HubError) {
                        // The hub answered and did not take it (a step-up to run, no session): nothing was stored.
                        if (SignInCoordinator.isRefusal(e)) attempt.mayHaveReachedHub = false
                        throw e
                    }
                }
            }
            load()
            flash = Flash.Added
            return true
        } catch (_: ActionDroppedException) {
            // The step-up was cancelled, or the answer is no longer wanted: nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: PasskeyException) {
            message = when (e.error) {
                PasskeyError.CANCELLED -> null
                PasskeyError.ALREADY_REGISTERED -> R.string.passkeys_exists
                // Android only: no screen lock, so the system's prompt cannot run.
                PasskeyError.USER_VERIFICATION_UNAVAILABLE -> R.string.android_no_screen_lock
                else -> R.string.stepup_failed
            }
        } catch (e: Exception) {
            error = e
        } finally {
            adding = false
        }
        return false
    }

    // One passkey

    /** A rename or a removal runs: the page keeps its buttons still. */
    var busy: Boolean by mutableStateOf(false)
        private set

    /** Renames a passkey (no step-up is asked). A failure is thrown for the page's alert. */
    suspend fun rename(passkey: Passkey, name: String) {
        val renamed = hub.call { it.renamePasskey(passkey.id, name) }
        passkeys = passkeys?.map { if (it.id == passkey.id) renamed else it }
        flash = Flash.Saved
    }

    /**
     * [rename] for a page: [busy] meanwhile, a failure in [error]; true once it is renamed. `404` (the key is gone
     * already) reads the list again, which the page leaves on its own.
     */
    suspend fun submitRename(passkey: Passkey, name: String): Boolean = act { rename(passkey, name) }

    /**
     * [remove] for a page, in the app's scope: a rotation or leaving the page must not drop the answer that says the key
     * is gone (and the Keystore's key with it). The page leaves on its own when the key is no longer in the list.
     */
    fun submitRemove(passkey: Passkey) {
        hub.launch { act { remove(passkey) } }
    }

    private suspend fun act(block: suspend () -> Unit): Boolean {
        if (busy) return false
        busy = true
        error = null
        try {
            block()
            return true
        } catch (_: ActionDroppedException) {
            // The step-up was cancelled, or the answer is no longer wanted: nothing to say.
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            if (e.code == HubErrorCode.NotFound) load() else error = e
        } catch (e: Exception) {
            // A failed prompt or key (the step-up): the alert says something went wrong.
            error = e
        } finally {
            busy = false
        }
        return false
    }

    /**
     * Removes a passkey (step-up). The hub ends every other session and withdraws the device links, and answers this
     * session's new token, which the client stores. A failure is thrown for the page's alert.
     *
     * A key of the app ([Passkey.app]) may be this phone's: the hub's list carries no credential id, so the keys the
     * hub lists for the person (`stepup/begin`'s `allowCredentials`) are read before and after, and the Keystore key
     * of a credential that left the list is deleted. A key of the app's other devices is not touched, nor is any key of
     * another person. When the lists cannot be read the Keystore key stays: it is dead, and a device link connects the
     * phone again.
     */
    suspend fun remove(passkey: Passkey) {
        val before = if (passkey.app != null) listedKeys() else null
        hub.call(stepUp = hub.text(R.string.stepup_action_passkey_remove)) { it.deletePasskey(passkey.id) }
        if (before != null) forgetRemovedKeys(before)
        passkeys = passkeys?.filterNot { it.id == passkey.id }
        flash = Flash.Removed
        load()
    }

    /** The credential ids the hub holds for the person, or null when they cannot be read now. */
    private suspend fun listedKeys(): List<ByteArray>? = try {
        val authenticator = hub.authenticator()
        if (authenticator == null) null else authenticator.listedCredentialIds(hub.call { it.stepUpBegin() })
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** The Keystore keys of the credentials [before] listed that the hub lists no more. */
    private suspend fun forgetRemovedKeys(before: List<ByteArray>) {
        try {
            val authenticator = hub.authenticator() ?: return
            val after = listedKeys() ?: return
            val gone = before.filter { id -> after.none { it.contentEquals(id) } }
            if (gone.isNotEmpty()) withContext(hub.keyContext) { authenticator.forgetKeys(gone) }
        } catch (_: PasskeyException) {
            // A store that refuses does not undo the removal the hub made.
        }
    }

    // Device links

    /**
     * Withdraws a waiting device link; true once it is gone (`404`: it was used or expired meanwhile, gone too). Any
     * other failure is shown ([error]) and the link stays. Either way the list is read again, so it shows what the hub
     * has.
     */
    suspend fun revoke(link: DeviceLink): Boolean {
        var gone = true
        try {
            hub.call { it.deleteDeviceLink(link.id) }
        } catch (_: ActionDroppedException) {
            return false
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            if (e.code != HubErrorCode.NotFound) {
                error = e
                gone = false
            }
        } catch (e: Exception) {
            error = e
            gone = false
        }
        if (gone) deviceLinks = deviceLinks.filterNot { it.id == link.id }
        readLinks()
        return gone
    }
}

/**
 * F7's logic: «Connect a device». The link is made as the page opens (the hub always asks for a step-up first)
 * (`DeviceLinkModel` of `fh:ios/FamilyHub/UI/Family/PasskeysView.swift`, family-hub v1.11.0).
 *
 * The link is in [phase] and nowhere else: it is answered once, never read again, never stored, never logged
 * ([CreatedLink.toString] leaves it out).
 */
@Stable
class DeviceLinkModel(private val hub: ActiveHub) {
    sealed interface Phase {
        data object Making : Phase

        data class Link(val link: CreatedLink) : Phase

        /** The hub refused: five links wait already ([limit], `409`), or another error. */
        data class Failed(val error: HubError, val limit: Boolean) : Phase
    }

    var phase: Phase by mutableStateOf(Phase.Making)
        private set

    /** The step-up was cancelled: the page closes. */
    var cancelled: Boolean by mutableStateOf(false)
        private set

    private var started = false

    /** Makes the first link of the page, once: a rotation shows the same page again and must not make another. */
    fun start() {
        if (started) return
        started = true
        submit()
    }

    /** [make] in the app's scope: a rotation or leaving the page must not drop the answer that holds the link. */
    fun submit() {
        hub.launch { make() }
    }

    private var making = false

    suspend fun make() {
        // One at a time: two quick taps would make two links, and both count toward the five.
        if (making) return
        making = true
        phase = Phase.Making
        try {
            phase = Phase.Link(hub.call(stepUp = hub.text(R.string.stepup_action_device_link)) { it.createDeviceLink() })
        } catch (_: ActionDroppedException) {
            cancelled = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: HubError) {
            phase = Phase.Failed(e, limit = e.code == HubErrorCode.Conflict)
        } catch (_: Exception) {
            phase = Phase.Failed(HubError(HubErrorCode.Other("unknown")), limit = false)
        } finally {
            making = false
        }
    }
}
