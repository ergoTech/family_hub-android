package familyhub.hubkit.client

/** The key store says the key itself is broken (on Android, `KeyPermanentlyInvalidatedException`), locked or not. */
class BrokenKeyException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** The key store says its failure is transient (busy, restarting): the key is fine, try again later. */
class TransientKeyException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A [SessionCipher] over a key in the device's key store that may break, and is made again when it does.
 *
 * A key that works only while the device is unlocked fails while it is locked, and the failure does not say so (the
 * Android Keystore throws a plain `InvalidKeyException` then). So the device's lock decides what a failure means:
 * - **unlocked** before the operation and after its failure: the key is broken. It is deleted; an [open] then throws
 *   [UnreadableSessionException] (the store deletes the file, the session is gone), a [seal] makes a new key and seals
 *   again;
 * - **locked** at either moment: the failure may pass. It is thrown as it is; the key and the files stay;
 * - [BrokenKeyException]: broken whatever the lock;
 * - [TransientKeyException]: thrown as it is, whatever the lock;
 * - [UnreadableSessionException] from the key (no key, a tag that does not match): the file's fault, the key stays.
 *
 * This holds only where the key store and [isDeviceLocked] agree on "unlocked": the platform key must not need an
 * unlocked device where the key store disagrees with the lock screen (Android 12 to 14, see `KeystoreSessionKey`).
 *
 * @param isDeviceLocked whether the device is locked now (`KeyguardManager.isDeviceLocked` on Android). If it throws,
 *   the operation is not tried and nothing is deleted.
 */
class RecoveringSessionCipher(private val key: Key, private val isDeviceLocked: () -> Boolean) : SessionCipher {
    /** The operations on one key in the platform's key store. */
    interface Key {
        /** Seals under the key; makes the key first when there is none. */
        fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed

        /**
         * Opens what [seal] made.
         *
         * @throws UnreadableSessionException when there is no key, or the tag does not match.
         * @throws BrokenKeyException when the key store says the key is invalidated.
         * @throws TransientKeyException when the key store says its failure is transient.
         */
        fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray

        /** Deletes the key; nothing happens when there is none. */
        fun delete()
    }

    @Synchronized
    override fun seal(plaintext: ByteArray, aad: ByteArray): SessionCipher.Sealed {
        val unlocked = !isDeviceLocked()
        try {
            return key.seal(plaintext, aad)
        } catch (e: TransientKeyException) {
            throw e
        } catch (_: BrokenKeyException) {
            key.delete()
        } catch (e: Exception) {
            if (!unlocked || isDeviceLocked()) throw e
            key.delete()
        }
        // A new key; a second failure is thrown.
        return key.seal(plaintext, aad)
    }

    @Synchronized
    override fun open(sealed: SessionCipher.Sealed, aad: ByteArray): ByteArray {
        val unlocked = !isDeviceLocked()
        try {
            return key.open(sealed, aad)
        } catch (e: UnreadableSessionException) {
            throw e
        } catch (e: TransientKeyException) {
            throw e
        } catch (e: BrokenKeyException) {
            key.delete()
            throw UnreadableSessionException("the key is broken", e)
        } catch (e: Exception) {
            if (!unlocked || isDeviceLocked()) throw e
            key.delete()
            throw UnreadableSessionException("the key failed while the device was unlocked", e)
        }
    }
}
