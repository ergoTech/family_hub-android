package familyhub.app.model

import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushEntryStore
import familyhub.hubkit.push.PushKeyStoreException
import familyhub.hubkit.push.PushPublicApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext

/**
 * This phone as a device of the hubs (`fh:docs/PUSH.md`, "Devices" and "Android"): its entry per person and hub, the
 * device keys that prove a confirmation came from it, and its registration there. The parts of `PushRegistrar` and
 * `ConfirmCenter` (`fh:ios/Shared/PushRegistrar.swift`, `fh:ios/FamilyHub/Confirm/ConfirmCenter.swift`, family-hub
 * v1.22.0) that need no push: this phone has no FCM token yet, so it is on a hub only once the person turned
 * confirmations on there.
 *
 * The requests of a device go one after another, a deletion last: a put that lands after the deletion would leave the hub
 * with a device this phone forgot. That can still happen when the put hangs longer than [forget] waits: the person then
 * deletes the device on the web.
 *
 * @param keyring null on Android 11, whose Keystore cannot hold the keys.
 * @param availability what keeps this phone from making keys now, null when nothing does; asks nobody.
 * @param bundle the applicationId, as the hub's `FH_APP_BUNDLES` names it.
 * @param language the app's language, a BCP 47 tag.
 * @param work where the stores and the Keystore run: they block their caller.
 */
class PhoneDevice(
    private val entries: PushEntryStore,
    private val keyring: DeviceKeyring?,
    private val publicApi: PushPublicApi,
    private val bundle: String,
    private val language: () -> String,
    private val availability: () -> DeviceKeyError? = { null },
    private val work: CoroutineContext = Dispatchers.IO,
) {
    /** One request of this device at a time. */
    private val turn = Mutex()

    /** What an answer writes and what [forget] deletes: an answer never brings a forgotten entry back. */
    private val kept = Any()

    /** This phone's keys on a hub, as far as this phone knows. */
    sealed interface Keys {
        /** This phone cannot hold any (Android 11, or no strong biometric hardware). */
        data object Unsupported : Keys

        /** None were made. */
        data object None : Keys

        /** They no longer work: a new fingerprint or face was enrolled, or the screen lock was removed. */
        data object Lost : Keys

        class Made(val deviceId: String, val fingerprint: String) : Keys
    }

    suspend fun keys(origin: HubOrigin, personId: String): Keys = withContext(work) {
        val keyring = keyring ?: return@withContext Keys.Unsupported
        val record = record(origin, personId)
        when {
            record == null -> if (availability() == DeviceKeyError.UNSUPPORTED) Keys.Unsupported else Keys.None
            keyring.provider.isLost(record) -> Keys.Lost
            else -> Keys.Made(record.deviceId, record.signFingerprint)
        }
    }

    /**
     * Makes new keys for the person on the hub at [origin] and proves them with one prompt titled [reason]; the keys it
     * had are gone then. The hub gets them with [register].
     *
     * @throws DeviceKeyException nothing changed.
     */
    suspend fun makeKeys(origin: HubOrigin, personId: String, reason: String) {
        withContext(work) {
            val keyring = keyring ?: throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)
            // Before the keys are made: a phone without a fingerprint gets the words for that, not a failure.
            availability()?.let { throw DeviceKeyException(it) }
            val entry = try {
                entries.entry(origin, personId) ?: PushDeviceEntry.make(origin, personId).also(entries::save)
            } catch (e: PushKeyStoreException) {
                throw DeviceKeyException(DeviceKeyError.KEY_STORE, e)
            }
            keyring.enable(entry.deviceId, origin, reason)
            // The hub was left while the prompt was up: its entry is gone, and nothing would find these keys again.
            synchronized(kept) {
                val left = try {
                    entries.entry(entry.deviceId) == null
                } catch (_: PushKeyStoreException) {
                    false
                }
                if (left) {
                    keyring.forget(entry.deviceId)
                    throw DeviceKeyException(DeviceKeyError.CANCELLED)
                }
            }
        }
    }

    /**
     * Puts this phone on the hub with its keys (`PUT /api/me/devices/{device}`), or again: the hub may have dropped it.
     * Null when it has no working keys there: nothing is sent.
     *
     * No kind of confirmation beyond the plain ones is offered (`confirm_features` is empty): the hub would send this
     * phone requests it cannot answer.
     */
    suspend fun register(api: HubApi, origin: HubOrigin, personId: String): PushDevice? = turn.withLock {
        withContext(work) {
            val record = record(origin, personId)?.takeIf { keyring?.provider?.isLost(it) == false }
            val entry = record?.let { entries.entry(it.deviceId) } ?: return@withContext null
            val registration = DeviceRegistration(
                entry = entry, bundle = bundle, keys = record.wire, confirmFeatures = emptyList(), lang = language(),
            )
            val answer = try {
                api.registerDevice(entry.deviceId, registration)
            } catch (e: HubError) {
                // The id is another person's there, and the proof names it: the next keys get a new one.
                if (e.code == HubErrorCode.DeviceTaken) forgetHere(entry)
                throw e
            }
            answer.secret?.let { secret ->
                synchronized(kept) { if (entries.entry(entry.deviceId) != null) entries.save(entry.withSecret(secret)) }
            }
            answer.device
        }
    }

    /** [register] once a session of the hub answers: at a launch and after signing in. A failure waits for the next one. */
    suspend fun refresh(api: HubApi, origin: HubOrigin, personId: String) {
        try {
            register(api, origin, personId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The hub does not answer or refuses: the page of the notifications says what it has.
        }
    }

    /**
     * This device leaves the hub at [origin] (signing out, removing it, another person): its keys and entry there are
     * forgotten here at once, whatever becomes of the rest, and the hub is asked to delete the device, with the session
     * ([api]) or the device's own secret, for [TELL_HUB_MS] at most. With [tellHub] off nothing is asked: the person's account is gone there.
     *
     * @param personId only this person's; null: whoever signed in there.
     */
    suspend fun forget(origin: HubOrigin, api: HubApi? = null, personId: String? = null, tellHub: Boolean = true) {
        // Not behind the request that may be on its way, nor stopped by the caller's time running out.
        val forgotten = withContext(NonCancellable + work) {
            try {
                entries.entries().filter { it.origin == origin && (personId == null || it.personId == personId) }
                    .onEach(::forgetHere)
            } catch (_: PushKeyStoreException) {
                emptyList()
            }
        }
        if (!tellHub || forgotten.isEmpty()) return
        // A hub that hangs must not take the time of the sign-out that comes next.
        withTimeoutOrNull(TELL_HUB_MS) { turn.withLock { forgotten.forEach { deleteThere(it, api) } } }
    }

    private suspend fun deleteThere(entry: PushDeviceEntry, api: HubApi?) {
        // One that never got its secret may be there all the same: its answer was lost.
        if (api != null && attempt { api.deleteDevice(entry.deviceId) }) return
        if (entry.secret != null) attempt { publicApi.deleteDevice(entry) }
    }

    /** Whether the hub took it, or had no such device. */
    private suspend fun attempt(request: suspend () -> Unit): Boolean = try {
        request()
        true
    } catch (e: HubError) {
        e.code == HubErrorCode.NotFound
    }

    /** The keys first: an entry left behind is found again and forgotten later, its keys would not be. */
    private fun forgetHere(entry: PushDeviceEntry): Unit = synchronized(kept) {
        try {
            keyring?.forget(entry.deviceId)
        } catch (_: DeviceKeyException) {
        }
        try {
            entries.delete(entry.deviceId)
        } catch (_: PushKeyStoreException) {
        }
    }

    /** The person's proven keys on a hub. A store that cannot be read now shows none, as on iOS (`try?`). */
    private fun record(origin: HubOrigin, personId: String): DeviceKeyRecord? = try {
        entries.entry(origin, personId)?.let { keyring?.record(it.deviceId, origin) }
    } catch (_: PushKeyStoreException) {
        null
    } catch (_: DeviceKeyException) {
        null
    }

    private companion object {
        /** How long [forget] waits for the hub: well inside what removing a hub has for all of its sign-out. */
        const val TELL_HUB_MS = 4_000L
    }
}
