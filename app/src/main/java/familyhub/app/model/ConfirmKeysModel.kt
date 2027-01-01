package familyhub.app.model

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import familyhub.app.R
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.ReceiverPinException
import familyhub.hubkit.models.PushDevice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job

/**
 * Family → «Notifications and calls» → «Confirmations», the logic (`ConfirmSettingsSection` of
 * `fh:ios/FamilyHub/Confirm/ConfirmViews.swift`, family-hub v1.23.0): turns confirmations on for this phone on the hub
 * (one prompt makes and proves its keys, then the hub registers them), shows what the hub has, and lists the receivers the
 * person trusts on this phone. Read and changed on
 * the main thread; Compose observes its fields.
 *
 * iOS shows the keys as soon as the iPhone made them; here the page says «on» only when the hub lists the same
 * fingerprint, and offers to send the keys again when it does not.
 */
@Stable
class ConfirmKeysModel(
    private val hub: ActiveHub,
    private val phone: PhoneDevice,
    /** The hub's list of devices changed: this phone was put there with its keys. */
    private val registered: suspend () -> Unit = {},
) {
    sealed interface State {
        /** Not read yet. */
        data object Unknown : State

        /** This phone cannot hold the keys. */
        data object Unsupported : State

        data object Off : State

        /** The keys no longer work: they have to be made again. */
        data object Lost : State

        /** The keys are made, and the hub does not have them. */
        data object NotOnHub : State

        /** The hub has this phone's keys: [fingerprint] is what it shows for them. */
        data class On(val fingerprint: String) : State
    }

    var state: State by mutableStateOf(State.Unknown)
        private set

    /** «Trusted receivers» of this hub. They may still be sent to while the keys are made anew. */
    var receivers: List<ReceiverPin> by mutableStateOf(emptyList())
        private set

    /** Keys are being made or sent. */
    var busy: Boolean by mutableStateOf(false)
        private set

    /** What the hub refused or did not answer, for the page's alert ([dismissError]). */
    var error: Throwable? by mutableStateOf(null)
        private set

    fun dismissError() {
        error = null
    }

    /** Reads this phone's keys against the [devices] the hub lists. */
    suspend fun show(devices: List<PushDevice>) {
        val (origin, person) = place() ?: return
        try {
            receivers = phone.onWork { phone.receivers.pins(origin) }
        } catch (e: ReceiverPinException) {
            error = e
        }
        state = when (val keys = phone.keys(origin, person)) {
            PhoneDevice.Keys.Unsupported -> State.Unsupported
            PhoneDevice.Keys.None -> State.Off
            PhoneDevice.Keys.Lost -> State.Lost
            is PhoneDevice.Keys.Made -> {
                val listed = devices.firstOrNull { it.id == keys.deviceId }?.keys?.sign
                if (listed == keys.fingerprint) State.On(keys.fingerprint) else State.NotOnHub
            }
        }
    }

    /**
     * «Confirm on this device» and «Make New Keys»: one prompt, then the hub gets the new keys. In the app's scope, not the
     * page's: the prompt outlives a rotation, and so must what waits for it.
     */
    fun enable(): Job = run { origin, person ->
        phone.makeKeys(origin, person, hub.text(R.string.confirm_faceid_enable))
        send(origin, person)
    }

    /** «Try Again»: the keys this phone already has, once more. */
    fun sendAgain(): Job = run(::send)

    /** «Forget»: the receiver is asked about again next time. */
    fun forget(pin: ReceiverPin): Job = hub.model.launch {
        try {
            receivers = phone.onWork {
                phone.receivers.delete(pin.origin, pin.module, pin.receiver)
                phone.receivers.pins(pin.origin)
            }
        } catch (e: ReceiverPinException) {
            error = e
        }
    }

    /** The service's name; its id when the person has no such service any more. */
    fun moduleName(id: String): String =
        hub.snapshot?.account?.modules?.firstOrNull { it.id == id }?.displayName(hub.language()) ?: id

    /** The hub takes new keys from a session of another passkey than the device's only after a step-up ([ActiveHub.call]). */
    private suspend fun send(origin: HubOrigin, person: String) {
        val device = try {
            hub.call(stepUp = hub.text(R.string.confirm_stepup_keys)) { phone.register(hub.phoneTarget(it, origin, person)) }
        } catch (e: Exception) {
            // The keys are made, whatever became of them: the page says so under the alert, if there is one.
            show(emptyList())
            throw e
        }
        show(listOfNotNull(device))
        if (device != null) registered()
    }

    private fun run(work: suspend (HubOrigin, String) -> Unit): Job = hub.model.launch {
        val (origin, person) = place() ?: return@launch
        if (busy) return@launch
        busy = true
        try {
            work(origin, person)
        } catch (_: ActionDroppedException) {
            // The step-up was cancelled, or the hub is not in front any more: the page shows what there is.
        } catch (e: CancellationException) {
            throw e
        } catch (e: DeviceKeyException) {
            said(e.error)
        } catch (e: HubError) {
            when {
                e.isConnectivity -> error = e
                // The page says it («The hub didn't take this device's keys»), with «Try Again».
                state == State.NotOnHub -> Unit
                // The keys went with the refusal (`device_taken`): only an alert can say it.
                else -> hub.model.alert(R.string.error_title, R.string.confirm_settings_notregistered)
            }
        } catch (e: Exception) {
            error = e
        } finally {
            busy = false
        }
    }

    private fun said(error: DeviceKeyError) {
        val words = when (error) {
            DeviceKeyError.CANCELLED -> return
            DeviceKeyError.UNSUPPORTED -> return run { state = State.Unsupported }
            DeviceKeyError.NOT_ENROLLED -> R.string.android_confirm_no_biometrics
            DeviceKeyError.FAILED, DeviceKeyError.INVALIDATED -> R.string.stepup_failed
            DeviceKeyError.KEY_STORE -> R.string.error_generic
        }
        hub.model.alert(R.string.error_title, words)
    }

    private fun place(): Pair<HubOrigin, String>? {
        val origin = HubOrigin.parse(hub.saved.origin) ?: return null
        val person = hub.me?.person?.id ?: return null
        return origin to person
    }
}
