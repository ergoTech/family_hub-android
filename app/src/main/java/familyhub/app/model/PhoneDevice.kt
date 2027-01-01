package familyhub.app.model

import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmMint
import familyhub.hubkit.confirm.ConfirmTrust
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyProvider
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.FormLabels
import familyhub.hubkit.confirm.FormMasks
import familyhub.hubkit.confirm.FormPins
import familyhub.hubkit.confirm.FormPinsException
import familyhub.hubkit.confirm.InMemoryReceiverPinStore
import familyhub.hubkit.confirm.KeptReceiverCodes
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.ReceiverPinException
import familyhub.hubkit.confirm.ReceiverPinStore
import familyhub.hubkit.confirm.UnlockedDeviceKeys
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushEntryStore
import familyhub.hubkit.push.PushKeyStoreException
import familyhub.hubkit.push.PushPublicApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Where this phone's push token comes from: Firebase Cloud Messaging in the app, a made-up one in tests. */
interface PushTokens {
    /** The build has a Firebase app to ask at all. Asks nobody. */
    val available: Boolean

    /**
     * The phone's token now; null when Google gives none (no Google Play services, no network). When there is one later,
     * the messaging service says so ([PhoneDevice.tokenChanged]). Never log it.
     */
    suspend fun token(): String?

    /** A phone or a build without pushes. */
    object None : PushTokens {
        override val available = false
        override suspend fun token(): String? = null
    }
}

/**
 * The places this phone was removed from on «Notifications and calls» (`offHubs` of
 * `fh:ios/FamilyHub/Push/PushCenter.swift`): it is not put there again until the person turns it on. Blocks.
 */
interface PushOffStore {
    fun isOff(origin: HubOrigin, personId: String): Boolean

    fun set(origin: HubOrigin, personId: String, off: Boolean)

    class InMemory : PushOffStore {
        private val off = java.util.Collections.synchronizedSet(HashSet<Pair<HubOrigin, String>>())

        override fun isOff(origin: HubOrigin, personId: String) = origin to personId in off

        override fun set(origin: HubOrigin, personId: String, off: Boolean) {
            if (off) this.off += origin to personId else this.off -= origin to personId
        }
    }
}

/**
 * This phone as a device of the hubs (`fh:docs/PUSH.md`, "Devices" and "Android"): its entry per person and hub, the
 * push token its hubs send to, the device keys that prove a confirmation came from it, and its registration there. The
 * parts of `PushRegistrar` and `ConfirmCenter` (`fh:ios/Shared/PushRegistrar.swift`,
 * `fh:ios/FamilyHub/Confirm/ConfirmCenter.swift`, family-hub v1.23.0) that an Android phone has.
 *
 * The phone is on a hub that says `fcm` once Google gave it a token; on any other only once the person turned
 * confirmations on there, without a token, as such a hub would ignore one. A phone the person removed from a hub
 * ([turnOff]) gets no new entry there until [turnOn], or until confirmations are turned on there.
 *
 * One loop per person and hub, and one request at a time: a word that comes while another is sent waits, together with
 * one that waits already. A word that fails for the network or the hub's own trouble is sent again after each of
 * [retryDelays], or with a newer word that comes; then it is left until the next launch or token. A deletion takes the same turn:
 * a put that lands after it would leave the hub with a device this phone forgot.
 *
 * One per process ([familyhub.app.push.AppPushes]): a new token may arrive with no screen of the app open.
 *
 * @param keyring null on Android 11, whose Keystore cannot hold device keys.
 * @param receivers the receivers of modules the person trusts on this phone.
 * @param codes the codes of receivers the person is pairing, kept from a form.
 * @param labels the labels of the forms this phone read, for the confirmations that name their fields.
 * @param formPins the fields for a receiver's code this phone has seen in forms: none of them may go.
 * @param formSeals the fields sealed to the device this phone has seen in forms: none of them may be sealed elsewhere.
 * @param formMasks which of those this phone ever drew masked.
 * @param availability what keeps this phone from making keys now, null when nothing does; asks nobody.
 * @param bundle the applicationId, as the hub's `FH_APP_BUNDLES` names it.
 * @param language the app's language, a BCP 47 tag: the hub writes its own alerts in it.
 * @param reach a hub that no screen has open, after a fresh discovery, with the person's session if this phone can read it
 *   now; null for a hub the app cannot use.
 * @param scope where the loops run: the process's, so that leaving a screen stops none.
 * @param work where the stores and the Keystore run: they block their caller.
 */
class PhoneDevice(
    private val entries: PushEntryStore,
    private val keyring: DeviceKeyring?,
    internal val publicApi: PushPublicApi,
    private val bundle: String,
    private val language: () -> String,
    private val tokens: PushTokens = PushTokens.None,
    private val reach: suspend (HubOrigin, String) -> Target? = { _, _ -> null },
    val receivers: ReceiverPinStore = InMemoryReceiverPinStore(),
    val codes: KeptReceiverCodes = KeptReceiverCodes(),
    val labels: FormLabels = FormLabels(),
    val formPins: FormPins = FormPins(),
    val formSeals: FormPins = FormPins(),
    val formMasks: FormMasks = FormMasks(),
    private val availability: () -> DeviceKeyError? = { null },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val work: CoroutineContext = Dispatchers.IO,
    private val retryDelays: List<Duration> = RETRY_DELAYS,
    private val off: PushOffStore = PushOffStore.InMemory(),
) {
    /** A hub to register with, and the client of the person's session there. */
    class Target(
        val origin: HubOrigin,
        val personId: String,
        /** Null where this phone has no session, or cannot read it now: only the device's own secret works there. */
        val api: HubApi?,
        /** The hub takes device keys (discovery's `confirm`): they are sent only then. */
        val confirm: Boolean,
        /** The hub takes this app's push token (discovery's `fcm`): it is sent only then. */
        val fcm: Boolean,
    )

    /** One person on one hub: this phone is one device there. */
    private data class Place(val origin: HubOrigin, val personId: String)

    /**
     * What is owed to a place. Two words make one that owes what both did ([plus]): nothing that waits is ever dropped for
     * another word. Whether some of it is done already is decided only when it is sent.
     */
    private class Word(
        /** Register (again): with the session of [target], or with the one [reach] finds. */
        val put: Boolean = false,
        val target: Target? = null,
        /** The put goes also when the hub got the same since the process started: it may have dropped the device. */
        val always: Boolean = false,
        /** Google gave a new push token. */
        val token: Boolean = false,
    ) {
        /** This word, and an [older] one that was not sent. */
        operator fun plus(older: Word?): Word = if (older == null) {
            this
        } else {
            Word(put || older.put, target ?: older.target, always || older.always, token || older.token)
        }
    }

    /** What a hub got last from this process. */
    private data class Sent(val token: String?, val lang: String?, val signKey: String?)

    /**
     * Guards the fields below, and the entries where two may write them: what an answer writes and what [forget] deletes
     * go one after the other, so an answer never brings a forgotten entry back.
     */
    private val kept = Any()
    private val words = HashMap<Place, Word>()

    /** The word each loop is sending; none is being sent for a place that was left. */
    private val current = HashMap<Place, Word>()
    private val loops = HashMap<Place, Job>()

    /** Ends the wait before the next try of a loop. */
    private val wakes = HashMap<Place, CompletableDeferred<Unit>>()
    private val targets = HashMap<HubOrigin, Target>()
    private val sent = HashMap<Place, Sent>()
    private val turns = HashMap<Place, Mutex>()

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

    /** This phone's proven keys on a hub, also ones that work no more; null without any. What answers a confirmation. */
    suspend fun confirmKeys(origin: HubOrigin, personId: String): DeviceKeyRecord? = withContext(work) { record(origin, personId) }

    /** [confirmKeys] that still work; null for ones a new fingerprint or face made useless. */
    suspend fun workingKeys(origin: HubOrigin, personId: String): DeviceKeyRecord? = withContext(work) {
        record(origin, personId)?.takeIf { keyring?.provider?.isLost(it) == false }
    }

    /** The proven keys of the device a push was sent to. */
    suspend fun confirmKeys(deviceId: String): DeviceKeyRecord? = withContext(work) {
        try {
            entries.entry(deviceId)?.let(::record)
        } catch (_: PushKeyStoreException) {
            null
        }
    }

    /** One prompt titled [reason] for the keys of [record] ([DeviceKeyProvider.unlock]). */
    suspend fun unlock(record: DeviceKeyRecord, reason: String): UnlockedDeviceKeys = withContext(work) {
        (keyring ?: throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)).provider.unlock(record, reason)
    }

    /** Signs a bundle this phone made ([DeviceKeyProvider.signBundle]). Blocks. */
    fun signBundle(record: DeviceKeyRecord, message: ByteArray): ByteArray =
        (keyring ?: throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)).provider.signBundle(record, message)

    /** Seals a form's submission to this phone's own keys ([DeviceKeyring.sealBundle]). Blocks. */
    fun sealBundle(parts: OpenedBundle, record: DeviceKeyRecord, binding: BundleBinding): String? =
        (keyring ?: throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)).sealBundle(parts, record, binding)

    /** One prompt titled [reason], and a bundle this phone sealed is open ([DeviceKeyring.openBundle]). */
    suspend fun openBundle(value: String, record: DeviceKeyRecord, binding: BundleBinding, reason: String): OpenedBundle =
        withContext(work) {
            (keyring ?: throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)).openBundle(value, record, binding, reason)
        }

    /** Runs what blocks on this phone's files and keys. */
    internal suspend fun <T> onWork(block: suspend () -> T): T = withContext(work) { block() }

    /** This phone's device id on a hub; null when it has no entry there. */
    suspend fun deviceId(origin: HubOrigin, personId: String): String? = withContext(work) {
        try {
            entries.entry(origin, personId)?.deviceId
        } catch (_: PushKeyStoreException) {
            null
        }
    }

    /** Whether Google gives this phone a push token now, so that a hub that says `fcm` can reach it. */
    suspend fun hasToken(): Boolean = token() != null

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
            // A phone removed from the hub comes back to it only with keys made: until then nothing is sent ([put]).
            val removed = off.isOff(origin, personId)
            val entry = try {
                synchronized(kept) { entryOrNew(Place(origin, personId)) }
            } catch (e: PushKeyStoreException) {
                throw DeviceKeyException(DeviceKeyError.KEY_STORE, e)
            }
            var made = false
            try {
                keyring.enable(entry.deviceId, origin, reason)
                made = true
            } finally {
                // A prompt cancelled or failed leaves a removed phone as it was: off the hub, with no entry. Unless
                // [turnOn] came while the prompt was up: the hub may have the device of this entry now.
                if (removed) {
                    if (made) off.set(origin, personId, false) else if (off.isOff(origin, personId)) forgetHere(entry)
                }
            }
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
     * Puts this phone on the hub now (`PUT /api/me/devices/{device}`) for a caller who waits for the answer: with its keys
     * and its token, as far as the hub takes them. Null when there is neither: nothing is sent. Not tried again.
     */
    suspend fun register(target: Target): PushDevice? {
        val place = Place(target.origin, target.personId)
        return turn(place).withLock {
            withContext(work) { entries.entry(place.origin, place.personId)?.let { put(place, target, it) } }
        }
    }

    /**
     * «Remove» of this phone on the page: [delete] asks the hub, then its keys and entry there are forgotten, and it stays
     * off the hub ([PushOffStore]). In the place's turn, so that no put lands after the deletion. A [delete] that throws
     * changes nothing.
     */
    suspend fun turnOff(origin: HubOrigin, personId: String, delete: suspend () -> Unit) {
        val place = Place(origin, personId)
        turn(place).withLock {
            delete()
            withContext(NonCancellable + work) {
                off.set(origin, personId, true)
                synchronized(kept) {
                    words -= place
                    current -= place
                    sent -= place
                    wakes.remove(place)?.complete(Unit)
                    try {
                        entries.entry(origin, personId)?.let(::forgetHere)
                    } catch (_: PushKeyStoreException) {
                    }
                }
            }
        }
    }

    /**
     * «Get them on this device»: this phone is put on the hub now, also after [turnOff]. Null where the hub or this phone
     * has no way to push: nothing is sent.
     */
    suspend fun turnOn(target: Target): PushDevice? {
        val place = Place(target.origin, target.personId)
        return turn(place).withLock {
            withContext(work) {
                off.set(target.origin, target.personId, false)
                synchronized(kept) { targets[target.origin] = target }
                if (!target.fcm || !tokens.available) return@withContext null
                fun entry() = synchronized(kept) { entryOrNew(place) }
                try {
                    put(place, target, entry(), keysMayWait = true)
                } catch (e: HubError) {
                    if (e.code != HubErrorCode.DeviceTaken) throw e
                    // The id is another person's there; [put] forgot it. Once more with a new one.
                    put(place, target, entry(), keysMayWait = true)
                }
            }
        }
    }

    /**
     * A session of the hub answered: this phone is put there (again), as at every launch and sign-in. The hub drops the
     * device, its keys and all, when Google refused an old token; this put brings it back. Not waited for, and nobody is
     * asked anything.
     *
     * @param always false: only when the hub has not got this token, language and keys since the process started.
     */
    fun refresh(target: Target, always: Boolean = true): Job {
        synchronized(kept) { targets[target.origin] = target }
        return say(Place(target.origin, target.personId), Word(put = true, target = target, always = always))
    }

    /** [refresh] of a saved hub that is not open: [reach] finds its session. Once per process. */
    fun refresh(origin: HubOrigin, personId: String): Job =
        say(Place(origin, personId), Word(put = true))

    /**
     * Google gave this phone a new token (`onNewToken`): each hub gets it at once, with the device's own secret, so no
     * session is needed. A hub that no longer knows the device (`404`) gets the whole registration, with the session if this
     * phone can read it now, else at the next launch. Returns when every hub was told or given up on; the telling goes on
     * without a caller who stops waiting.
     */
    suspend fun tokenChanged() {
        val all = withContext(work) {
            try {
                entries.entries()
            } catch (_: PushKeyStoreException) {
                emptyList()
            }
        }
        all.mapNotNull { entry -> entry.personId?.let { say(Place(entry.origin, it), Word(token = true)) } }.joinAll()
    }

    /**
     * This device leaves the hub at [origin] (signing out, removing it, another person): its keys and entry there are
     * forgotten here at once, whatever becomes of the rest, and the hub is asked to delete the device, with the session
     * ([api]) or the device's own secret. The request goes on without the caller, who waits only while the session is
     * needed for it, and for [TELL_HUB_MS] at most. With [tellHub] off nothing is asked: the person's account is gone there.
     *
     * @param personId only this person's; null: whoever signed in there.
     */
    suspend fun forget(origin: HubOrigin, api: HubApi? = null, personId: String? = null, tellHub: Boolean = true) {
        // Not behind the request that may be on its way, nor stopped by the caller's time running out.
        val forgotten = withContext(NonCancellable + work) {
            // Whom the person trusts on the hub is theirs: the next one to sign in there is asked again.
            try {
                receivers.deleteAll(origin)
            } catch (_: ReceiverPinException) {
            }
            codes.deleteAll(origin)
            labels.deleteAll(origin)
            for (deleteAll in listOf(formPins::deleteAll, formSeals::deleteAll, formMasks::deleteAll)) {
                try {
                    deleteAll(origin)
                } catch (_: FormPinsException) {
                }
            }
            synchronized(kept) {
                fun left(place: Place) = place.origin == origin && (personId == null || place.personId == personId)
                targets[origin]?.let { if (left(Place(origin, it.personId))) targets -= origin }
                words.keys.removeAll(::left)
                current.keys.removeAll(::left)
                sent.keys.removeAll(::left)
                wakes.filterKeys(::left).values.forEach { it.complete(Unit) }
                try {
                    entries.entries().filter { e -> e.personId?.let { left(Place(e.origin, it)) } == true }.onEach(::forgetHere)
                } catch (_: PushKeyStoreException) {
                    emptyList()
                }
            }
        }
        if (!tellHub || forgotten.isEmpty()) return
        val told = forgotten.map { entry ->
            scope.launch(work) { turn(Place(origin, entry.personId.orEmpty())).withLock { deleteThere(entry, api) } }
        }
        // A hub that hangs must not take the time of the sign-out that comes next.
        if (api != null) withTimeoutOrNull(TELL_HUB_MS) { told.joinAll() }
    }

    // The loops

    /** @return the loop that sends the word. */
    private fun say(place: Place, word: Word): Job = synchronized(kept) {
        words[place] = word + words[place]
        wakes.remove(place)?.complete(Unit) // a waiting retry goes at once, with the newer word
        loops[place] ?: scope.launch(work, start = CoroutineStart.LAZY) { run(place) }.also { loops[place] = it }
    }.also { it.start() }

    private suspend fun run(place: Place) {
        var failures = 0
        try {
            while (true) {
                val word = synchronized(kept) {
                    val next = words.remove(place)
                    if (next == null) {
                        loops -= place
                        current -= place
                    } else {
                        current[place] = next
                    }
                    next
                } ?: return
                try {
                    turn(place).withLock { send(place, word) }
                    failures = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!CallRetry.isRetryable(e) || failures >= retryDelays.size) continue
                    val wake = synchronized(kept) {
                        if (current[place] !== word) return@synchronized null // the hub was left meanwhile
                        // With a newer word that waits already it goes now.
                        val newer = words[place]
                        words[place] = newer?.plus(word) ?: word
                        if (newer == null) CompletableDeferred<Unit>().also { wakes[place] = it } else null
                    } ?: continue
                    withTimeoutOrNull(retryDelays[failures++]) { wake.await() }
                    synchronized(kept) { if (wakes[place] === wake) wakes -= place }
                }
            }
        } catch (e: CancellationException) {
            synchronized(kept) { loops -= place }
            throw e
        }
    }

    private suspend fun send(place: Place, word: Word) {
        if (!word.put) return sendToken(place)
        val before = synchronized(kept) { sent[place] }
        if (word.target == null && !word.always && before != null) {
            // This process put the phone there: only a token is news, to a hub that took one or may take one now.
            if (word.token || before.token != null) sendToken(place)
            return
        }
        val target = word.target ?: target(place) ?: return
        if (target.api == null) return sendToken(place, target)
        // The put carries the token of its moment: a new one needs nothing more.
        val entry = entry(place, word, target) ?: return
        try {
            put(place, target, entry, word.always, keysMayWait = true)
        } catch (e: HubError) {
            if (e.code != HubErrorCode.DeviceTaken || !target.fcm) throw e
            // The id is another person's there; [put] forgot it. Once more with a new one, never in a circle.
            entry(place, word, target)?.let { put(place, target, it, keysMayWait = true) }
        }
    }

    /** This phone's entry on the hub, made now where the hub takes the token; null where there is nothing to register. */
    private fun entry(place: Place, word: Word, target: Target): PushDeviceEntry? = synchronized(kept) {
        entries.entry(place.origin, place.personId)?.let { return it }
        // Not for a hub that was left while its discovery was read, nor one the person removed this phone from.
        if (!target.fcm || !tokens.available || current[place] !== word || off.isOff(place.origin, place.personId)) {
            null
        } else {
            entryOrNew(place)
        }
    }

    /** Under [kept]: two callers never make two entries of one place. */
    private fun entryOrNew(place: Place): PushDeviceEntry =
        entries.entry(place.origin, place.personId) ?: PushDeviceEntry.make(place.origin, place.personId).also(entries::save)

    /** The session of the place: the open one, else [reach]'s. */
    private suspend fun target(place: Place): Target? =
        synchronized(kept) { targets[place.origin] }?.takeIf { it.personId == place.personId }
            ?: reach(place.origin, place.personId)

    private suspend fun sendToken(place: Place, known: Target? = null) {
        // Before Google is asked for a token this hub would not take.
        if (known != null && !known.fcm) return
        val entry = entries.entry(place.origin, place.personId) ?: return
        val token = token() ?: return
        if (synchronized(kept) { sent[place] }?.token == token) return
        // Only to a hub that says it takes one: a fresh discovery when no screen has the hub open.
        val target = (known ?: target(place))?.takeIf { it.fcm } ?: return
        if (entry.secret != null) {
            try {
                publicApi.updateFcmToken(entry, token)
                synchronized(kept) {
                    if (entries.entry(entry.deviceId) != null) sent[place] = (sent[place] ?: Sent(null, null, null)).copy(token = token)
                }
                return
            } catch (e: HubError) {
                if (e.code != HubErrorCode.NotFound) throw e
            }
            // The hub dropped the device: its secret is worth nothing, and only a session can register it again.
            synchronized(kept) {
                sent -= place
                if (entries.entry(entry.deviceId) == null) return
                entries.save(entry.withSecret(null))
            }
        }
        put(place, target, entry.withSecret(null), keysMayWait = true)
    }

    /**
     * The registration itself, in the turn of its place. Null when the hub takes nothing this phone has, or has it all
     * (unless [always]).
     *
     * With its keys go the kinds of confirmations beyond the plain ones that this app answers (`confirm_features`): the hub
     * sends a phone no request it does not name.
     *
     * @param keysMayWait keys the hub takes only after a step-up do not hold the token back: the phone is put without them,
     *   and the person sends them from the page. Otherwise the refusal is the caller's.
     */
    private suspend fun put(
        place: Place,
        target: Target,
        entry: PushDeviceEntry,
        always: Boolean = true,
        keysMayWait: Boolean = false,
    ): PushDevice? {
        val api = target.api ?: return null
        if (off.isOff(place.origin, place.personId)) return null
        val record = if (target.confirm) record(entry)?.takeIf { keyring?.provider?.isLost(it) == false } else null
        val token = if (target.fcm) token() else null
        if (record == null && token == null) return null
        val lang = language()
        val now = Sent(token, lang, record?.wire?.sign)
        if (!always && synchronized(kept) { sent[place] } == now) return null
        fun registration(withKeys: Boolean) = DeviceRegistration(
            entry = entry,
            bundle = bundle,
            keys = record?.wire.takeIf { withKeys },
            confirmFeatures = CONFIRM_FEATURES.takeIf { record != null && withKeys },
            lang = lang,
            fcmToken = token,
        )
        val answer = try {
            try {
                api.registerDevice(entry.deviceId, registration(withKeys = true))
            } catch (e: HubError) {
                if (e.code != HubErrorCode.StepUpRequired || !keysMayWait || record == null || token == null) throw e
                api.registerDevice(entry.deviceId, registration(withKeys = false))
            }
        } catch (e: HubError) {
            // The id is another person's there, and the proof names it: the next keys get a new one.
            if (e.code == HubErrorCode.DeviceTaken) forgetHere(entry)
            throw e
        }
        val left = synchronized(kept) {
            if (entries.entry(entry.deviceId) == null) return@synchronized true
            answer.secret?.let { entries.save(entry.withSecret(it)) }
            sent[place] = now
            false
        }
        // The hub was left while it answered, and only this answer has the secret of the device it made.
        if (left && answer.secret != null) attempt { publicApi.deleteDevice(entry.withSecret(answer.secret)) }
        return answer.device
    }

    /** One the hub would refuse is none. */
    private suspend fun token(): String? = if (tokens.available) tokens.token()?.let(DeviceRegistration::pushToken) else null

    private fun turn(place: Place): Mutex = synchronized(kept) { turns.getOrPut(place, ::Mutex) }

    private suspend fun deleteThere(entry: PushDeviceEntry, api: HubApi?) {
        // One that never got its secret may be there all the same: its answer was lost.
        if (api != null && attempt { api.deleteDevice(entry.deviceId) }) return
        if (entry.secret != null) attempt { publicApi.deleteDevice(entry) }
    }

    /** Whether the hub took it, or had no such device. No other failure stops what comes next, nor the process. */
    private suspend fun attempt(request: suspend () -> Unit): Boolean = try {
        request()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        (e as? HubError)?.code == HubErrorCode.NotFound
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
        entries.entry(origin, personId)?.let(::record)
    } catch (_: PushKeyStoreException) {
        null
    }

    private fun record(entry: PushDeviceEntry): DeviceKeyRecord? = try {
        keyring?.record(entry.deviceId, entry.origin)
    } catch (_: DeviceKeyException) {
        null
    }

    companion object {
        /** What the confirmation's sheet answers: pairing a receiver, and making a bundle's values. */
        val CONFIRM_FEATURES: List<String> = listOf(ConfirmTrust.FEATURE, ConfirmMint.FEATURE)

        /** The waits before a failed word is sent again (`PushRegistrar.retryDelays`). */
        val RETRY_DELAYS: List<Duration> = listOf(5.seconds, 20.seconds, 60.seconds)

        /** How long [forget] waits for the hub: well inside what removing a hub has for all of its sign-out. */
        private const val TELL_HUB_MS = 4_000L
    }
}
