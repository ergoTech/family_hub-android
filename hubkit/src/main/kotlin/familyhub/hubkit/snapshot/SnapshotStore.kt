package familyhub.hubkit.snapshot

import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.SessionCipher
import familyhub.hubkit.client.UnreadableSessionException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Keys the snapshots' file names: HMAC-SHA256 under a key of this install's own, so a listing of the folder cannot
 * confirm a guessed hub or person. On Android a Keystore key (`KeystoreSnapshotStore` in `:hubkit-android`); the tests
 * and the fakes use [HmacSnapshotNames].
 */
fun interface SnapshotNames {
    /** The HMAC-SHA256 of [message]. */
    fun mac(message: ByteArray): ByteArray
}

/** [SnapshotNames] under a [salt] in memory (`SnapshotStore.makeSalt` and its salt on iOS). */
class HmacSnapshotNames(salt: ByteArray) : SnapshotNames {
    private val key = SecretKeySpec(salt.copyOf(), ALGORITHM)

    override fun mac(message: ByteArray): ByteArray = Mac.getInstance(ALGORITHM).run {
        init(key)
        doFinal(message)
    }

    companion object {
        private const val ALGORITHM = "HmacSHA256"

        /** The size of a salt. */
        const val SALT_BYTES = 32

        /** A new random salt. */
        fun makeSalt(): ByteArray = ByteArray(SALT_BYTES).also(SecureRandom()::nextBytes)
    }
}

/**
 * The snapshots on disk: one file per (hub origin, person), in the app's own storage (`noBackupFilesDir` on Android, so
 * no backup carries them away). Ported from `fh:ios/HubKit/Sources/HubKit/Snapshot/SnapshotStore.swift` (family-hub
 * v1.11.0), with the file sealed instead of the iOS data protection class.
 *
 * - A file is the format byte (1), the 12-byte nonce, then the [SnapshotJson] plaintext sealed by [cipher] (AES-256-GCM
 *   with a Keystore key on Android) and its tag. The additional data is the format byte and `<origin> <person id>`,
 *   so a file moved into another's place does not open. Every write goes to a new file moved into place in one step.
 * - A file's name is keyed by [names] (an HMAC of the origin, then of the person), so a listing of the folder can't
 *   confirm a guessed hub; every file of a hub shares its prefix.
 * - A file whose bytes can never be opened (cut short, another format, a tag that does not match, a key that is gone),
 *   of another schema version, that does not decode, or that names another hub or person is deleted and ignored. A
 *   file that cannot be read now (the device is locked, the key store failed for now) is ignored and kept: [read] says
 *   [Read.Unavailable], so the app never writes over it. [sweep] deletes the files of other versions and of no saved
 *   hub.
 * - Bounds: a file over [MAX_BYTES] is not written and the old one goes; at most [MAX_FILES] files are kept (the least
 *   recently written go first).
 *
 * Every operation holds the store's lock and blocks: callers run it off the main thread.
 *
 * @param directory where the files live; made on the first write.
 */
class SnapshotStore(val directory: File, private val cipher: SessionCipher, private val names: SnapshotNames) {
    /** What [read] found. */
    sealed interface Read {
        data class Found(val snapshot: HubSnapshot) : Read

        /** No snapshot: no file, or one that was refused and deleted. */
        data object None : Read

        /** A file is there and cannot be read now (the device is locked): it stays as it is. */
        data object Unavailable : Read
    }

    private val lock = Any()

    /**
     * The file of a hub and person: `<keyed hash of the origin>-<keyed hash of the person>.snapshot`, so nothing about
     * either shows in the name.
     */
    fun file(origin: HubOrigin, personId: String): File =
        File(directory, prefix(origin) + digest("person\n$personId") + EXTENSION)

    /** The snapshot of a hub and person. */
    fun read(origin: HubOrigin, personId: String): Read = synchronized(lock) {
        val file = file(origin, personId)
        if (!file.exists()) return Read.None
        when (val opened = open(file, origin, personId)) {
            is Opened.Snapshot -> {
                val s = opened.snapshot
                if (s.origin == origin && s.personId == personId) return Read.Found(s)
                removeQuietly(file)
                Read.None
            }
            Opened.Refused -> {
                removeQuietly(file)
                Read.None
            }
            Opened.NotNow -> Read.Unavailable
        }
    }

    /**
     * Writes a snapshot over the one of its hub and person. False when it was not written: too large (the old file
     * goes then), or the key or the disk refused it (a locked device, no space).
     */
    fun write(snapshot: HubSnapshot): Boolean =
        writePlaintext(snapshot.origin, snapshot.personId, SnapshotJson.encode(snapshot, SCHEMA_VERSION))

    /** Seals [plaintext] into the file of a hub and person: [write], and the tests' files of other shapes. */
    internal fun writePlaintext(origin: HubOrigin, personId: String, plaintext: ByteArray): Boolean = synchronized(lock) {
        val file = file(origin, personId)
        if (HEADER_BYTES + plaintext.size + TAG_BYTES > MAX_BYTES) {
            removeQuietly(file)
            return false
        }
        val sealed = try {
            cipher.seal(plaintext, aad(origin, personId))
        } catch (_: Exception) {
            return false
        }
        if (sealed.nonce.size != NONCE_BYTES) return false
        val out = ByteArray(1 + NONCE_BYTES + sealed.ciphertext.size)
        out[0] = FORMAT
        sealed.nonce.copyInto(out, 1)
        sealed.ciphertext.copyInto(out, 1 + NONCE_BYTES)
        try {
            writeAtomically(file, out)
        } catch (_: IOException) {
            return false
        }
        prune(keeping = file)
        true
    }

    /** Deletes the snapshot of a hub and person. */
    fun delete(origin: HubOrigin, personId: String) = synchronized(lock) { removeQuietly(file(origin, personId)) }

    /** Deletes every snapshot of a hub, whoever's. */
    fun deleteAll(origin: HubOrigin) = synchronized(lock) {
        val prefix = prefix(origin)
        files().filter { it.name.startsWith(prefix) }.forEach(::removeQuietly)
    }

    /** Deletes every snapshot. */
    fun deleteAll() = synchronized(lock) { files().forEach(::removeQuietly) }

    /**
     * Deletes every file that belongs to none of [kept] (the saved hubs and their people), every file of another schema
     * version or that can never be read, and what an interrupted write left behind. A file that can't be read now (a
     * locked device) stays.
     */
    fun sweep(kept: List<Pair<HubOrigin, String>>) = synchronized(lock) {
        val owners = kept.associateBy { (origin, person) -> file(origin, person).name }
        directory.listFiles()?.filter { it.isFile && it.name.endsWith(TEMP_EXTENSION) }?.forEach(::removeQuietly)
        for (file in files()) {
            val (origin, person) = owners[file.name] ?: run {
                removeQuietly(file)
                null
            } ?: continue
            when (val opened = open(file, origin, person)) {
                is Opened.Snapshot ->
                    if (opened.snapshot.origin != origin || opened.snapshot.personId != person) removeQuietly(file)
                Opened.Refused -> removeQuietly(file)
                Opened.NotNow -> Unit
            }
        }
    }

    /** The snapshot files there are now. */
    fun files(): List<File> = synchronized(lock) {
        directory.listFiles()?.filter { it.isFile && it.name.endsWith(EXTENSION) }.orEmpty()
    }

    // Private

    private sealed interface Opened {
        data class Snapshot(val snapshot: HubSnapshot) : Opened

        /** Never readable: of another format or schema, a tag that does not match, not a snapshot. */
        data object Refused : Opened

        /** Not readable now. */
        data object NotNow : Opened
    }

    private fun open(file: File, origin: HubOrigin, personId: String): Opened {
        val bytes = try {
            file.readBytes()
        } catch (_: IOException) {
            return Opened.NotNow
        }
        if (bytes.size < HEADER_BYTES + TAG_BYTES || bytes[0] != FORMAT) return Opened.Refused
        val sealed = SessionCipher.Sealed(
            nonce = bytes.copyOfRange(1, HEADER_BYTES),
            ciphertext = bytes.copyOfRange(HEADER_BYTES, bytes.size),
        )
        val plaintext = try {
            cipher.open(sealed, aad(origin, personId))
        } catch (_: UnreadableSessionException) {
            return Opened.Refused
        } catch (_: Exception) {
            return Opened.NotNow
        }
        return when (val decoded = SnapshotJson.decode(plaintext, SCHEMA_VERSION)) {
            is SnapshotJson.Decoded.Snapshot -> Opened.Snapshot(decoded.snapshot)
            SnapshotJson.Decoded.OtherSchema, SnapshotJson.Decoded.Damaged -> Opened.Refused
        }
    }

    /** Writes [bytes] to a file next to [file], flushed to the disk, then moves it into place in one step. */
    private fun writeAtomically(file: File, bytes: ByteArray) {
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("cannot create the snapshot directory")
        }
        val temp = File.createTempFile(file.name, TEMP_EXTENSION, directory)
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

    /** Keeps at most [MAX_FILES] files, dropping the least recently written (never [keeping]). */
    private fun prune(keeping: File) {
        val all = files()
        if (all.size <= MAX_FILES) return
        all.filter { it.name != keeping.name }
            .sortedBy { it.lastModified() }
            .take(all.size - MAX_FILES)
            .forEach(::removeQuietly)
    }

    /** As Swift's `try? removeItem`: a file that cannot be deleted stays. */
    private fun removeQuietly(file: File) {
        file.delete()
    }

    private fun prefix(origin: HubOrigin): String = digest("origin\n${origin.string}") + "-"

    /** 16 hex characters of the keyed hash. */
    private fun digest(text: String): String =
        names.mac(text.encodeToByteArray()).copyOf(DIGEST_BYTES).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    companion object {
        /** The version of the snapshot's layout. A change that an older file would not read into bumps it. */
        const val SCHEMA_VERSION = 1

        /** The largest file written: 4 MiB. */
        const val MAX_BYTES = 4 shl 20

        /** The most snapshots kept: one per saved hub is the norm. */
        const val MAX_FILES = 16

        /** A snapshot file's name ends so. */
        const val EXTENSION = ".snapshot"

        private const val TEMP_EXTENSION = ".tmp"
        private const val FORMAT: Byte = 1
        private const val NONCE_BYTES = 12
        private const val HEADER_BYTES = 1 + NONCE_BYTES
        private const val TAG_BYTES = 16
        private const val DIGEST_BYTES = 8

        /** The additional data of a file: the format byte, then `<origin> <person id>`. */
        private fun aad(origin: HubOrigin, personId: String): ByteArray =
            byteArrayOf(FORMAT) + "${origin.string} $personId".encodeToByteArray()
    }
}
