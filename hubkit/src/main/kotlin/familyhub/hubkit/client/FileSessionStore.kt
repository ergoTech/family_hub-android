package familyhub.hubkit.client

import familyhub.hubkit.models.SessionToken
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

/**
 * Seals and opens the session files of a [FileSessionStore]: an AEAD cipher with a 12-byte nonce and the key out of the
 * app's reach. On Android, AES-256-GCM with a key in the Android Keystore (`KeystoreSessionKey` in `:hubkit-android`,
 * under a [RecoveringSessionCipher]); the tests use a software key.
 */
interface SessionCipher {
    /** A sealed plaintext: the nonce, and the ciphertext with its tag. */
    class Sealed(val nonce: ByteArray, val ciphertext: ByteArray)

    /** Encrypts [plaintext] under a new nonce of the cipher's own choosing, with [aad] as additional data. */
    fun seal(plaintext: ByteArray, aad: ByteArray): Sealed

    /**
     * Decrypts what [seal] made with the same [aad].
     *
     * @throws UnreadableSessionException when these bytes can never be opened: the tag does not match (the file was
     *   changed, or sealed by another key), or the key is gone or permanently invalidated. Any other exception is a
     *   failure that may pass (the device is locked, the key store is busy): the caller keeps the file.
     */
    fun open(sealed: Sealed, aad: ByteArray): ByteArray
}

/** Sealed bytes that can never be opened: the [FileSessionStore] deletes their file. */
class UnreadableSessionException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The sessions in files, one per (hub origin, person id), each sealed by a [SessionCipher]: the Android counterpart of
 * `KeychainSessionStore` (`fh:ios/HubKit/Sources/HubKit/Client/SessionStore.swift`), whose item secret is the same JSON.
 *
 * A file is the format version (one byte, 1), the 12-byte nonce, then the ciphertext and its tag. The plaintext is the
 * [StoredSession] as JSON (`origin`, `person_id`, `session_id`, `token`, `expires_at`, as the Keychain item's secret on
 * iOS). The additional data is the version byte and `<origin> <person id>`, so a file moved into another person's
 * place does not open. The file is named by the SHA-256 of `<origin> <person id>` in hex, so neither shows in the name.
 *
 * A file that can never be read is deleted and read as no session, so the person signs in again (as `session(...)`
 * does on iOS): cut short, of another version, a tag that does not match, a key that is gone or invalidated, JSON of
 * another shape, or a session of another origin or person, or with a malformed token, or a key that broke while the
 * device was unlocked ([RecoveringSessionCipher]). Any other failure (the device is locked, a disk error) is thrown and
 * deletes nothing.
 *
 * Every operation holds the store's lock. One store per [directory]: two on the same one would not share it.
 *
 * @param directory where the files live: on Android in `noBackupFilesDir`, so no backup carries them away.
 */
class FileSessionStore(private val directory: File, private val cipher: SessionCipher) : SessionStore {
    private val lock = Any()

    override fun session(origin: HubOrigin, personId: String): StoredSession? = synchronized(lock) {
        val file = file(origin, personId)
        if (!file.exists()) return null
        val bytes = file.readBytes()
        val plaintext = try {
            open(bytes, account(origin, personId))
        } catch (_: UnreadableSessionException) {
            null
        }
        val session = try {
            plaintext?.let(StoredSessionJson::decode)
        } finally {
            plaintext?.fill(0)
        }
        if (session == null || session.origin != origin || session.personId != personId ||
            !SessionToken.isWellFormed(session.token)
        ) {
            // A file this version cannot read is useless: remove it, so the person signs in again.
            remove(file)
            return null
        }
        session
    }

    override fun save(session: StoredSession) {
        synchronized(lock) {
            val account = account(session.origin, session.personId)
            val plaintext = StoredSessionJson.encode(session)
            val sealed = try {
                cipher.seal(plaintext, aad(account))
            } finally {
                plaintext.fill(0)
            }
            check(sealed.nonce.size == NONCE_BYTES) { "the cipher's nonce is not $NONCE_BYTES bytes" }
            val out = ByteArray(1 + NONCE_BYTES + sealed.ciphertext.size)
            out[0] = VERSION
            sealed.nonce.copyInto(out, 1)
            sealed.ciphertext.copyInto(out, 1 + NONCE_BYTES)
            write(file(session.origin, session.personId), out)
        }
    }

    override fun delete(origin: HubOrigin, personId: String) {
        synchronized(lock) { remove(file(origin, personId)) }
    }

    /** The file of this person on this hub. */
    fun file(origin: HubOrigin, personId: String): File = File(directory, name(account(origin, personId)))

    /** The plaintext of a file's [bytes]; throws [UnreadableSessionException] when they can never be opened. */
    private fun open(bytes: ByteArray, account: String): ByteArray {
        if (bytes.size < 1 + NONCE_BYTES + TAG_BYTES || bytes[0] != VERSION) {
            throw UnreadableSessionException("not a session file of this version")
        }
        val sealed = SessionCipher.Sealed(
            nonce = bytes.copyOfRange(1, 1 + NONCE_BYTES),
            ciphertext = bytes.copyOfRange(1 + NONCE_BYTES, bytes.size),
        )
        return cipher.open(sealed, aad(account))
    }

    /** Writes [bytes] to a file next to [file], flushed to the disk, then moves it into place in one step. */
    private fun write(file: File, bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("cannot create the session directory")
        }
        // A name of its own: a write never shares its temporary file with another one.
        val temp = File.createTempFile(file.name, ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(bytes)
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun remove(file: File) {
        if (!file.delete() && file.exists()) throw IOException("cannot delete the session file")
    }

    companion object {
        private const val VERSION: Byte = 1
        private const val NONCE_BYTES = 12
        private const val TAG_BYTES = 16

        /** `<origin> <person id>`: the Keychain item's account on iOS (`KeychainSessionStore.account`). */
        internal fun account(origin: HubOrigin, personId: String): String = "${origin.string} $personId"

        /** The additional data of a file: the version byte, then the account. */
        private fun aad(account: String): ByteArray = byteArrayOf(VERSION) + account.encodeToByteArray()

        /** The file name of an account: its SHA-256 in hex. */
        private fun name(account: String): String =
            MessageDigest.getInstance("SHA-256").digest(account.encodeToByteArray())
                .joinToString("") { "%02x".format(it.toInt() and 0xFF) } + ".session"
    }
}

/** A [StoredSession] as JSON, the keys of the iOS Keychain item's secret. */
internal object StoredSessionJson {
    fun encode(s: StoredSession): ByteArray {
        val obj = JsonObject(
            sortedMapOf(
                "origin" to JsonPrimitive(s.origin.string),
                "person_id" to JsonPrimitive(s.personId),
                "session_id" to JsonPrimitive(s.sessionId),
                "token" to JsonPrimitive(s.token),
                "expires_at" to JsonPrimitive(HubJson.formatTime(s.expiresAt)),
            ),
        )
        return HubJson.json.encodeToString(JsonElement.serializer(), obj).encodeToByteArray()
    }

    /** The session, or null when [bytes] are not one. */
    fun decode(bytes: ByteArray): StoredSession? {
        val obj = try {
            HubJson.parse(bytes) as? JsonObject
        } catch (_: IllegalArgumentException) {
            null
        } ?: return null
        fun string(key: String): String? = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return StoredSession(
            origin = string("origin")?.let(HubOrigin::parse) ?: return null,
            personId = string("person_id") ?: return null,
            sessionId = string("session_id") ?: return null,
            token = string("token") ?: return null,
            expiresAt = string("expires_at")?.let(HubJson::parseTime) ?: return null,
        )
    }
}
