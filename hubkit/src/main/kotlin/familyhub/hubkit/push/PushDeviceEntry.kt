package familyhub.hubkit.push

import familyhub.hubkit.auth.WebAuthnWire
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.client.UnreadableSessionException
import familyhub.hubkit.links.LinkAscii
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.Base64

/**
 * The device entry the app made for one person on one hub (`fh:docs/PUSH.md`, "Devices"): the random device id, the key
 * its pushes are sealed with and, once the hub registered it, the device's own secret. Refuses a malformed device id or
 * a seal key of another size.
 *
 * Ported from `PushDeviceEntry` in `fh:ios/HubKit/Sources/HubKit/Push/PushKeyStore.swift` (family-hub v1.22.0).
 */
class PushDeviceEntry(
    /** `^[A-Za-z0-9_-]{16,64}$`, random per hub: the `r` of its pushes. */
    val deviceId: String,
    /** The hub. */
    val origin: HubOrigin,
    /** 32 random bytes: the key of the device's sealed payloads. Never log it. */
    val sealKey: ByteArray,
    /** The device's secret from its registration; null until then. Never log it. */
    val secret: String? = null,
    /** The person on that hub; null for an entry that only opens a push. [PushEntryStore] keeps none without. */
    val personId: String? = null,
) {
    init {
        require(isDeviceId(deviceId)) { "a malformed device id" }
        require(sealKey.size == PushSeal.KEY_BYTES) { "the seal key is not ${PushSeal.KEY_BYTES} bytes" }
    }

    /** The same entry with the secret the hub's registration answered (or none). */
    fun withSecret(secret: String?): PushDeviceEntry = PushDeviceEntry(deviceId, origin, sealKey, secret, personId)

    /** Never prints the key or the secret. */
    override fun toString(): String =
        "PushDeviceEntry($deviceId, $origin, ${if (secret == null) "not registered" else "registered"})"

    companion object {
        /** A new entry: 18 random bytes as the device id (24 base64url characters), and a random seal key. */
        fun make(origin: HubOrigin, personId: String): PushDeviceEntry {
            val random = SecureRandom()
            fun bytes(count: Int) = ByteArray(count).also(random::nextBytes)
            return PushDeviceEntry(WebAuthnWire.base64Url(bytes(18)), origin, bytes(PushSeal.KEY_BYTES), personId = personId)
        }

        /** Whether [text] is a device id the hub takes. */
        fun isDeviceId(text: String): Boolean =
            text.length in 16..64 && text.encodeToByteArray().all(LinkAscii::isBase64Url)
    }
}

/**
 * Where the app keeps its device entries: one per person and hub. Every method throws [PushKeyStoreException] when the
 * store cannot be read or written now.
 */
interface PushEntryStore : PushKeyStore {
    /** Every entry of every hub. */
    fun entries(): List<PushDeviceEntry>

    /** Saves an entry, replacing the one of the same device id. */
    fun save(entry: PushDeviceEntry)

    /** No error when there is none. */
    fun delete(deviceId: String)

    /** The entry of one person on one hub; null when the app made none. */
    fun entry(origin: HubOrigin, personId: String): PushDeviceEntry? =
        entries().firstOrNull { it.origin == origin && it.personId == personId }
}

/** The entries in memory: tests and fake hubs. */
class InMemoryPushEntryStore : PushEntryStore {
    private val kept = LinkedHashMap<String, PushDeviceEntry>()

    @Synchronized
    override fun entries(): List<PushDeviceEntry> = kept.values.toList()

    @Synchronized
    override fun entry(deviceId: String): PushDeviceEntry? = kept[deviceId]

    @Synchronized
    override fun save(entry: PushDeviceEntry) {
        kept[entry.deviceId] = entry
    }

    @Synchronized
    override fun delete(deviceId: String) {
        kept -= deviceId
    }
}

/**
 * The entries in files, one per device id, each sealed by a [SessionCipher]: the counterpart of `KeychainPushKeyStore`
 * in `fh:ios/HubKit/Sources/HubKit/Push/PushKeyStore.swift` (family-hub v1.22.0). The key behind the cipher must work while
 * the device is locked: a push arrives then too.
 *
 * A file is the format version (one byte, 1), the 12-byte nonce, then the ciphertext and its tag; the plaintext is the
 * entry as JSON with the names of iOS's record. The additional data is the version and the device id, so a file under
 * another entry's name does not open. A file that can never be read is deleted and counts as no entry: the app makes a new
 * one. Any other failure is thrown and deletes nothing.
 *
 * One store per [directory], on Android in `noBackupFilesDir`.
 */
class FilePushEntryStore(private val directory: File, private val cipher: SessionCipher) : PushEntryStore {
    private val lock = Any()

    override fun entries(): List<PushDeviceEntry> = synchronized(lock) {
        directory.list().orEmpty().filter { it.endsWith(SUFFIX) }.sorted().mapNotNull { read(it.removeSuffix(SUFFIX)) }
    }

    override fun entry(deviceId: String): PushDeviceEntry? = synchronized(lock) { read(deviceId) }

    override fun save(entry: PushDeviceEntry): Unit = synchronized(lock) {
        requireNotNull(entry.personId) { "an entry of nobody" }
        refusing {
            val plaintext = encode(entry)
            val sealed = try {
                cipher.seal(plaintext, aad(entry.deviceId))
            } finally {
                plaintext.fill(0)
            }
            check(sealed.nonce.size == NONCE_BYTES) { "the cipher's nonce is not $NONCE_BYTES bytes" }
            write(file(entry.deviceId), byteArrayOf(VERSION) + sealed.nonce + sealed.ciphertext)
        }
    }

    override fun delete(deviceId: String): Unit = synchronized(lock) {
        if (PushDeviceEntry.isDeviceId(deviceId)) refusing { remove(file(deviceId)) }
    }

    private fun read(deviceId: String): PushDeviceEntry? {
        // Nothing but a device id names a file.
        if (!PushDeviceEntry.isDeviceId(deviceId)) return null
        return refusing {
            val file = file(deviceId)
            if (!file.exists()) return null
            val bytes = file.readBytes()
            val entry = try {
                if (bytes.size <= 1 + NONCE_BYTES || bytes[0] != VERSION) throw UnreadableSessionException("another version")
                val sealed = SessionCipher.Sealed(
                    nonce = bytes.copyOfRange(1, 1 + NONCE_BYTES),
                    ciphertext = bytes.copyOfRange(1 + NONCE_BYTES, bytes.size),
                )
                val plaintext = cipher.open(sealed, aad(deviceId))
                try {
                    decode(plaintext)
                } finally {
                    plaintext.fill(0)
                }
            } catch (_: UnreadableSessionException) {
                null
            }
            entry?.takeIf { it.deviceId == deviceId } ?: run {
                remove(file)
                null
            }
        }
    }

    private fun write(file: File, bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) throw IOException("no directory")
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
        if (!file.delete() && file.exists()) throw IOException("cannot delete the device entry")
    }

    private fun file(deviceId: String) = File(directory, deviceId + SUFFIX)

    /** The key store and the disk fail in many ways; to the caller each is a store that cannot be used now. */
    private inline fun <T> refusing(work: () -> T): T = try {
        work()
    } catch (e: Exception) {
        throw PushKeyStoreException("the device entries cannot be used now", e)
    }

    private companion object {
        const val VERSION: Byte = 1
        const val NONCE_BYTES = 12
        const val SUFFIX = ".entry"

        fun aad(deviceId: String): ByteArray = byteArrayOf(VERSION) + deviceId.encodeToByteArray()

        fun encode(e: PushDeviceEntry): ByteArray {
            val members = sortedMapOf<String, JsonElement>(
                "device_id" to JsonPrimitive(e.deviceId),
                "origin" to JsonPrimitive(e.origin.string),
                "person_id" to JsonPrimitive(e.personId),
                "seal_key" to JsonPrimitive(Base64.getEncoder().encodeToString(e.sealKey)),
            )
            e.secret?.let { members["secret"] = JsonPrimitive(it) }
            return HubJson.json.encodeToString(JsonElement.serializer(), JsonObject(members)).encodeToByteArray()
        }

        /** The entry of [bytes]; null when they hold none. */
        fun decode(bytes: ByteArray): PushDeviceEntry? = try {
            val root = HubJson.parse(bytes) as? JsonObject
            fun string(key: String): String? = (root?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
            PushDeviceEntry(
                deviceId = string("device_id").orEmpty(),
                origin = requireNotNull(string("origin")?.let(HubOrigin::parse)),
                sealKey = Base64.getDecoder().decode(string("seal_key").orEmpty()),
                secret = string("secret"),
                personId = requireNotNull(string("person_id")),
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
