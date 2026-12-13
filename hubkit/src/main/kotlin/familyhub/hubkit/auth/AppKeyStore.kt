package familyhub.hubkit.auth

import familyhub.hubkit.client.HubOrigin
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant

/**
 * A key of the app authenticator without its secret: what the app keeps next to the private key
 * (`AppKey` in `fh:ios/HubKit/Sources/HubKit/Auth/AppKeyStore.swift`, family-hub v1.11.0).
 *
 * @property rpId the RP ID the key signs for (discovery's `gatekeeper.rp_id`).
 * @property origin the origin the key signs for (discovery's `gatekeeper.public_url`).
 * @property userName `user.name` of the registration options, to name the person when several can sign in.
 * @property userDisplayName `user.displayName` of the registration options.
 * @property createdAt when the key was made.
 * @property isPending true from the registration until [AppAuthenticator.commit]: the hub may not know the key yet.
 */
class AppKey(
    credentialId: ByteArray,
    val rpId: String,
    val origin: HubOrigin,
    userHandle: ByteArray,
    val userName: String,
    val userDisplayName: String,
    val createdAt: Instant,
    val isPending: Boolean,
) {
    private val id = credentialId.copyOf()
    private val handle = userHandle.copyOf()

    /** `SHA-256(0x04 || X || Y)` of the public key, 32 bytes: the credential id the hub knows. */
    val credentialId: ByteArray get() = id.copyOf()

    /** The person's user handle: `user.id` of the registration options (the bytes of the person id). */
    val userHandle: ByteArray get() = handle.copyOf()

    /** Whether this key's credential id is [other]. */
    fun hasCredentialId(other: ByteArray): Boolean = id.contentEquals(other)

    /** Whether this key's user handle is [other]. */
    fun hasUserHandle(other: ByteArray): Boolean = handle.contentEquals(other)

    /** The same key with [isPending] set as given. */
    fun withPending(isPending: Boolean): AppKey =
        AppKey(id, rpId, origin, handle, userName, userDisplayName, createdAt, isPending)

    override fun equals(other: Any?): Boolean = other is AppKey &&
        other.id.contentEquals(id) && other.rpId == rpId && other.origin == origin &&
        other.handle.contentEquals(handle) && other.userName == userName &&
        other.userDisplayName == userDisplayName && other.createdAt == createdAt && other.isPending == isPending

    override fun hashCode(): Int = id.contentHashCode()

    override fun toString(): String =
        "AppKey(${WebAuthnWire.base64Url(id)}, $rpId, $origin, pending=$isPending)"
}

/** A key [AppKeyStore.create] made: its record as kept, and its public key for the registration. */
class NewAppKey(val key: AppKey, val publicKey: ECPublicKey)

/**
 * Where the app authenticator keeps its keys (`AppKeyStore` in `fh:ios/HubKit/Sources/HubKit/Auth/AppKeyStore.swift`,
 * family-hub v1.11.0). A key is addressed by its credential id.
 *
 * Unlike iOS's, the private key never leaves the store: the Android Keystore does not hand it out. So the store makes
 * the key pair itself ([create]) and gives a [Signature] to sign with ([signature]), where iOS's store takes and gives
 * the raw scalar. `KeystoreAppKeyStore` (`:hubkit-android`) is the real one; [InMemoryAppKeyStore] serves tests and
 * previews.
 *
 * Every failure is a [PasskeyException].
 */
interface AppKeyStore {
    /** The keys kept for an RP ID, pending and lost ones included, in any order. */
    fun keys(rpId: String): List<AppKey>

    /** Every key kept, for every hub, pending and lost ones included, in any order. */
    fun allKeys(): List<AppKey>

    /**
     * Makes a new P-256 key pair and keeps it with the record [record] gives for its credential id
     * (`SHA-256(0x04 || X || Y)`). Returns the record as kept and the public key.
     *
     * Throws [PasskeyError.USER_VERIFICATION_UNAVAILABLE] when the store cannot make a key that needs the device
     * owner (no secure screen lock), [PasskeyError.KEY_STORE] for any other refusal; nothing is kept then.
     */
    fun create(record: (credentialId: ByteArray) -> AppKey): NewAppKey

    /** Replaces the record of a kept key (the one with the same credential id); [PasskeyError.UNKNOWN_KEY] when none. */
    fun update(key: AppKey)

    /** The public key of a kept key: [PasskeyError.UNKNOWN_KEY] when none, [PasskeyError.KEY_LOST] when it is lost. */
    fun publicKey(key: AppKey): ECPublicKey

    /**
     * A `SHA256withECDSA` signature, initialized for signing with the key's private key, which signs DER. A Keystore
     * key signs only once the device owner authenticated for this very object ([UserVerifier.verifyUser] with it).
     * [PasskeyError.UNKNOWN_KEY] when there is no such key, [PasskeyError.KEY_LOST] when it is lost.
     */
    fun signature(key: AppKey): Signature

    /**
     * Whether the key's record is kept but its private key can no longer sign (the Keystore invalidated or deleted it:
     * the screen lock was removed). Asks nobody. False for a key that is not kept.
     */
    fun isLost(key: AppKey): Boolean

    /** Deletes a key, its record and its private key; deleting one that is gone is not an error. */
    fun delete(key: AppKey)
}

/**
 * Deletes every key made for an origin (pending and lost ones too) and none of any other origin, even under the same
 * RP ID: "forget this hub's keys". Keys that are already gone are not an error. Stops at the first failure.
 */
fun AppKeyStore.deleteKeys(origin: HubOrigin) {
    for (key in allKeys()) if (key.origin == origin) delete(key)
}

/**
 * Keys in memory, software P-256 keys from the JCA, for tests and previews
 * (`InMemoryAppKeyStore` in `fh:ios/HubKit/Sources/HubKit/Auth/AppKeyStore.swift`). Never for real keys: they vanish
 * with the process. Robolectric has no Android Keystore, so the app's JVM tests use this one.
 *
 * @param newKeyPair the source of new key pairs: random P-256 pairs unless a test fixes one.
 */
class InMemoryAppKeyStore(
    private val newKeyPair: () -> KeyPair = { randomP256() },
) : AppKeyStore {
    private class Entry(val key: AppKey, val pair: KeyPair)

    private val entries = LinkedHashMap<String, Entry>()

    private fun id(key: AppKey) = WebAuthnWire.base64Url(key.credentialId)

    override fun keys(rpId: String): List<AppKey> = allKeys().filter { it.rpId == rpId }

    override fun allKeys(): List<AppKey> = synchronized(entries) { entries.values.map { it.key } }

    override fun create(record: (credentialId: ByteArray) -> AppKey): NewAppKey {
        val pair = newKeyPair()
        val publicKey = pair.public as? ECPublicKey ?: throw PasskeyException(PasskeyError.KEY_STORE)
        val credentialId = WebAuthnWire.credentialId(publicKey)
        val key = record(credentialId)
        if (!key.hasCredentialId(credentialId)) throw PasskeyException(PasskeyError.KEY_STORE)
        synchronized(entries) {
            if (entries.containsKey(id(key))) throw PasskeyException(PasskeyError.KEY_STORE)
            entries[id(key)] = Entry(key, pair)
        }
        return NewAppKey(key, publicKey)
    }

    override fun update(key: AppKey) = synchronized(entries) {
        val entry = entries[id(key)] ?: throw PasskeyException(PasskeyError.UNKNOWN_KEY)
        entries[id(key)] = Entry(key, entry.pair)
    }

    override fun publicKey(key: AppKey): ECPublicKey = entry(key).pair.public as ECPublicKey

    override fun signature(key: AppKey): Signature =
        Signature.getInstance("SHA256withECDSA").apply { initSign(entry(key).pair.private) }

    override fun isLost(key: AppKey): Boolean = false

    override fun delete(key: AppKey) {
        synchronized(entries) { entries.remove(id(key)) }
    }

    private fun entry(key: AppKey): Entry =
        synchronized(entries) { entries[id(key)] } ?: throw PasskeyException(PasskeyError.UNKNOWN_KEY)

    companion object {
        /** A random software P-256 key pair. */
        fun randomP256(): KeyPair =
            KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }
}
