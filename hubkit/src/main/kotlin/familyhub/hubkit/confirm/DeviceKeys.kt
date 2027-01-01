package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.tabs.ModuleForm
import java.time.Instant

// The phone's device keys (`fh:docs/PUSH.md`, "Device keys" and "Android"): a P-256 signing key and a P-256 key
// agreement key per hub and device entry, which need strong biometrics and die when a new fingerprint or face is
// enrolled, and a third one, the bundle key (P-256 signing, no biometrics), which signs every bundle this phone seals and
// which the phone verifies a bundle's signature with before it opens one. The bundle key is never registered with the hub.
//
// The private parts never leave the platform's key store: this file knows them only through a [DeviceKeyProvider]
// (`KeystoreDeviceKeys` in `:hubkit-android`).
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/DeviceKeys.swift (family-hub v1.23.0). Not ported: the export's
// opener of many bundles.

/** Why the device keys could not be made or used. */
enum class DeviceKeyError {
    /** This device cannot hold them: no strong biometric hardware, or no hardware-backed key agreement (Android 12). */
    UNSUPPORTED,

    /** No fingerprint or face is enrolled. The person can enrol one. */
    NOT_ENROLLED,

    /** The person cancelled the prompt. */
    CANCELLED,

    /** The biometrics did not match, or another failure that may pass: try again. */
    FAILED,

    /** The keys no longer work: a new fingerprint or face was enrolled, or they are not this device's. Make new ones. */
    INVALIDATED,

    /** The key store, or the file the record is in, refused. */
    KEY_STORE,
}

/** A [DeviceKeyError], thrown; [cause] is the platform's failure behind it, when there is one. */
class DeviceKeyException(val error: DeviceKeyError, cause: Throwable? = null) : Exception(error.name, cause)

/** The `keys` of a device's registration: the public keys and the proof, base64url. */
data class DeviceKeysWire(val sign: String, val agree: String, val proof: String)

/**
 * One device entry's keys as the app keeps them. Nothing in it is secret: [alias] names the private keys in the
 * platform's key store.
 */
class DeviceKeyRecord(
    val deviceId: String,
    val origin: HubOrigin,
    /** What the provider finds the three private keys by. New keys get a new one. */
    val alias: String,
    /** The public keys, 65 bytes each (X9.63). */
    val signPublic: ByteArray,
    val agreePublic: ByteArray,
    /** What this phone verifies its own bundles with; it never leaves the phone. */
    val bundlePublic: ByteArray,
    val createdAt: Instant,
    /** [signPublic]'s signature (`r || s`) over [ConfirmCrypto.keysStatement]; null until the person's prompt made it. */
    val proof: ByteArray? = null,
) {
    /** The same keys, proven. */
    fun withProof(proof: ByteArray) =
        DeviceKeyRecord(deviceId, origin, alias, signPublic, agreePublic, bundlePublic, createdAt, proof)

    /** What the registration carries under `keys`; null without a proof. */
    val wire: DeviceKeysWire?
        get() = proof?.let {
            DeviceKeysWire(ConfirmFormat.encode(signPublic), ConfirmFormat.encode(agreePublic), ConfirmFormat.encode(it))
        }

    /** The signing key's id (a decision's `device_key`). */
    val signKid: String get() = ConfirmFormat.kid(signPublic)

    /** The key agreement key's id (a bundle's `kid`). */
    val agreeKid: String get() = ConfirmFormat.kid(agreePublic)

    /** What the person compares: the signing key's fingerprint. */
    val signFingerprint: String get() = ConfirmFormat.fingerprint(signPublic)

    override fun toString(): String =
        "DeviceKeyRecord($deviceId, $origin, sign $signKid, agree $agreeKid, ${if (proof == null) "not " else ""}proven)"
}

/**
 * The keys after one prompt ([DeviceKeyProvider.unlock]).
 *
 * Narrower than iOS's, whose Face ID covers any number of uses until the value is dropped: on Android the prompt
 * authorizes one signature, and the key agreement key for the few seconds after it. A second [sign], or an [open] that
 * comes too late, is [DeviceKeyError.FAILED] and needs a new prompt.
 */
class UnlockedDeviceKeys(
    val signPublic: ByteArray,
    val agreePublic: ByteArray,
    /** The record's bundle key: a bundle opens only when its signature verifies with it. */
    val bundlePublic: ByteArray,
    signer: (ByteArray) -> ByteArray,
    private val opener: (DeviceBundle, BundleBinding) -> OpenedBundle,
) {
    private val lock = Any()
    private var signer: ((ByteArray) -> ByteArray)? = signer

    /** ECDSA P-256 over SHA-256 of [message], `r || s`. Once. */
    fun sign(message: ByteArray): ByteArray {
        val once = synchronized(lock) { signer.also { signer = null } }
            ?: throw DeviceKeyException(DeviceKeyError.FAILED)
        return once(message)
    }

    /**
     * Opens [bundle], sealed to this phone and signed with its bundle key, for [binding].
     *
     * @throws ConfirmException when it does not open ([DeviceBundle.open]).
     * @throws DeviceKeyException when the key agreement key refused.
     */
    fun open(bundle: DeviceBundle, binding: BundleBinding): OpenedBundle = opener(bundle, binding)
}

/**
 * The key agreement key after one prompt, to open one bundle (`fh:docs/CONTRACT.md`, "Sealed prefill"): it has no
 * `sign`, and the prompt behind it authorized no signature, so biometrics given to open saved data can never sign a
 * decision. Made only by [DeviceKeyProvider.unlockOpener], used inside [DeviceKeyring.openBundle], never kept in a model.
 */
class DeviceBundleOpener(opener: (DeviceBundle, BundleBinding) -> OpenedBundle) : AutoCloseable {
    private val lock = Any()
    private var opener: ((DeviceBundle, BundleBinding) -> OpenedBundle)? = opener

    /** As [UnlockedDeviceKeys.open]; [DeviceKeyError.INVALIDATED] once it was closed. */
    fun open(bundle: DeviceBundle, binding: BundleBinding): OpenedBundle {
        val open = synchronized(lock) { opener } ?: throw DeviceKeyException(DeviceKeyError.INVALIDATED)
        return open(bundle, binding)
    }

    /** Ends it: opening again needs a new prompt. */
    override fun close() = synchronized(lock) { opener = null }
}

/**
 * What makes and unlocks device keys. The calls that do not suspend block on the key store. Every method throws
 * [DeviceKeyException].
 */
interface DeviceKeyProvider {
    /** Makes the three keys of a device entry, under an alias of their own (no prompt). No proof yet. */
    fun make(deviceId: String, origin: HubOrigin, now: Instant): DeviceKeyRecord

    /** One prompt titled [reason], then the signing key signs once and the key agreement key opens. */
    suspend fun unlock(record: DeviceKeyRecord, reason: String): UnlockedDeviceKeys

    /** One prompt titled [reason], then only the key agreement key: no signature is authorized. */
    suspend fun unlockOpener(record: DeviceKeyRecord, reason: String): DeviceBundleOpener

    /**
     * Signs [message] (a [DeviceBundle.statement]) with the record's bundle key, without a prompt: ECDSA P-256 over
     * SHA-256, `r || s`.
     */
    fun signBundle(record: DeviceKeyRecord, message: ByteArray): ByteArray

    /**
     * Whether the record's keys are gone for good (a new fingerprint or face was enrolled, the screen lock was removed).
     * Asks nobody. False when the key store does not say.
     */
    fun isLost(record: DeviceKeyRecord): Boolean

    /** Deletes the record's private keys; no error when there are none. */
    fun delete(record: DeviceKeyRecord)
}

/** Where the app keeps its device key records, one per device entry. Failures are [DeviceKeyError.KEY_STORE]. */
interface DeviceKeyStore {
    /** The record of a device entry; null when there is none (or it cannot be read by this version). */
    fun record(deviceId: String): DeviceKeyRecord?

    /** Saves a record, replacing the one of the same device id. */
    fun save(record: DeviceKeyRecord)

    /** No error when there is none. */
    fun delete(deviceId: String)
}

/** Records in memory: tests and fake hubs. */
class InMemoryDeviceKeyStore : DeviceKeyStore {
    private val records = HashMap<String, DeviceKeyRecord>()

    @Synchronized
    override fun record(deviceId: String): DeviceKeyRecord? = records[deviceId]

    @Synchronized
    override fun save(record: DeviceKeyRecord) {
        records[record.deviceId] = record
    }

    @Synchronized
    override fun delete(deviceId: String) {
        records -= deviceId
    }
}

/** The device keys of every device entry: made, proven and kept, and unlocked for one confirmation or one bundle. */
class DeviceKeyring(val store: DeviceKeyStore, val provider: DeviceKeyProvider) {
    /** The proven keys of the device entry [deviceId] on the hub at [origin]; null when there are none. */
    fun record(deviceId: String, origin: HubOrigin): DeviceKeyRecord? =
        store.record(deviceId)?.takeIf { it.origin == origin && it.proof != null }

    /**
     * Makes new keys for a device entry and proves them (one prompt titled [reason]). They replace the ones it had only
     * once they are proven and saved: a prompt the person cancels changes nothing. [origin] is the hub's public URL, which
     * the proof names with the device id.
     */
    suspend fun enable(deviceId: String, origin: HubOrigin, reason: String, now: Instant = Instant.now()): DeviceKeyRecord {
        val old = store.record(deviceId)
        val made = provider.make(deviceId, origin, now)
        val proven = try {
            val statement = ConfirmCrypto.keysStatement(origin.string, deviceId, made.signPublic, made.agreePublic)
            made.withProof(provider.unlock(made, reason).sign(statement)).also(store::save)
        } catch (e: Throwable) {
            deleteQuietly(made)
            throw e
        }
        old?.let(::deleteQuietly)
        return proven
    }

    /**
     * Seals one form submission's device-sealed values with its text fields bound in ([ModuleForm.bundleParts];
     * `fh:docs/CONTRACT.md`, "Sealed to the device") to the key agreement key of [record], never to a key from the network,
     * and signs it with the record's bundle key, without a prompt. Null when no such field has a value: no bundle is sent.
     *
     * @throws DeviceKeyException the keys are gone: nothing is sealed to a key that opens nothing.
     * @throws ConfirmException the values do not fit ([ConfirmError.TOO_LARGE]) or are none a bundle can hold.
     */
    fun sealBundle(parts: OpenedBundle, record: DeviceKeyRecord, binding: BundleBinding): String? {
        val values = parts.values.filterValues { it.isNotEmpty() }
        if (values.isEmpty()) return null
        if (provider.isLost(record)) throw DeviceKeyException(DeviceKeyError.INVALIDATED)
        val bound = parts.bound.filterValues { it.isNotEmpty() }
        return DeviceBundle.seal(values, bound, record.agreePublic, binding) { provider.signBundle(record, it) }
    }

    /**
     * The sealed prefill's one prompt (`fh:docs/CONTRACT.md`, "Sealed prefill"): opens [value], a bundle this phone
     * sealed and signed, for [binding], with only the key agreement key. Never forgets the keys.
     *
     * @throws DeviceKeyException no prompt, cancelled, or the keys are gone.
     * @throws ConfirmException it does not open.
     */
    suspend fun openBundle(value: String, record: DeviceKeyRecord, binding: BundleBinding, reason: String): OpenedBundle {
        val bundle = DeviceBundle.parse(value)
        return provider.unlockOpener(record, reason).use { it.open(bundle, binding) }
    }

    /** Forgets a device entry's keys: they are unusable, or the device leaves the hub. */
    fun forget(deviceId: String) {
        val record = store.record(deviceId)
        store.delete(deviceId)
        record?.let(::deleteQuietly)
    }

    /** Private keys no record names are of no use to anybody: one the key store refuses to delete stops nothing. */
    private fun deleteQuietly(record: DeviceKeyRecord) {
        try {
            provider.delete(record)
        } catch (_: DeviceKeyException) {
        }
    }
}
