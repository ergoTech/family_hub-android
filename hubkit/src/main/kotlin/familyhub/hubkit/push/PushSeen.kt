package familyhub.hubkit.push

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.time.Instant

/**
 * The notifications a device already handled, so that a duplicate (delivery is at least once: `fh:docs/PUSH.md`,
 * "Threats") is never shown, acted on or rung a second time.
 *
 * A list holds keys, each until a time; it is small and bounded ([PushSeen.CAPACITY]): an expired key is dropped, and
 * past the capacity the key that expires first goes. Each use keeps a list of its own: the alerts shown, the taps
 * acted on, the calls that rang.
 *
 * Ported from `fh:ios/HubKit/Sources/HubKit/Push/PushSeen.swift` (family-hub v1.11.0).
 */
interface PushSeenStore {
    /**
     * Marks [key] as seen until [until]. True when it was not seen yet (or its mark had expired at [now]); false for a
     * duplicate. A store that cannot read its list answers true: a duplicate is better than a lost notification.
     */
    fun markFirst(key: String, until: Instant, now: Instant): Boolean
}

/** The keys and the list's rules. */
object PushSeen {
    /** The most keys a list keeps. */
    const val CAPACITY = 256

    /** How long an alert's id is remembered: when shown and when tapped. */
    val ALERT_WINDOW: Duration = Duration.ofHours(24)

    /** How long after its `exp` a call's id is remembered: a call that rang (or ended) is never rung again. */
    val CALL_GRACE: Duration = Duration.ofMinutes(15)

    private const val KEY_BYTES = 16

    /**
     * The key of a notification: its hub and its id, hashed, so the list names neither; a hub cannot mark another
     * hub's ids.
     */
    fun key(origin: HubOrigin, id: String): String =
        MessageDigest.getInstance("SHA-256").digest("${origin.string}|$id".encodeToByteArray())
            .copyOf(KEY_BYTES).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    /** Marks [key] in [list] (keys and their expiry, Unix seconds): see [PushSeenStore.markFirst]. */
    internal fun mark(
        list: MutableMap<String, Long>,
        key: String,
        until: Instant,
        now: Instant,
        capacity: Int = CAPACITY,
    ): Boolean {
        list.values.removeIf { it <= now.epochSecond }
        val seen = list[key]
        val expiry = until.epochSecond + if (until.nano > 0) 1 else 0
        list[key] = maxOf(seen ?: 0, expiry)
        while (list.size > capacity) {
            list.remove(list.entries.minWith(compareBy({ it.value }, { it.key })).key)
        }
        return seen == null
    }
}

/**
 * A list in a [file], so a duplicate is known after the process died: the counterpart of `KeychainPushSeenStore`. The
 * file holds hashes and times only, so it is not sealed. On Android it belongs in `noBackupFilesDir`.
 *
 * A file that does not read as a list is an empty one; a write that fails leaves the old list. One store per [file]:
 * two on the same one would not share the lock, and the later write of the two wins.
 */
class FilePushSeenStore(private val file: File) : PushSeenStore {
    private val lock = Any()

    override fun markFirst(key: String, until: Instant, now: Instant): Boolean = synchronized(lock) {
        val list = try {
            read()
        } catch (_: IOException) {
            return true
        }
        val first = PushSeen.mark(list, key, until, now)
        try {
            write(list)
        } catch (_: IOException) {
            // The mark is lost: this notification may show again.
        }
        first
    }

    private fun read(): MutableMap<String, Long> {
        if (!file.exists()) return HashMap()
        val bytes = file.readBytes()
        return try {
            HashMap(HubJson.decode(SERIALIZER, bytes))
        } catch (_: IllegalArgumentException) {
            HashMap()
        }
    }

    /** Writes a file next to [file], flushed to the disk, then moves it into place in one step. */
    private fun write(list: Map<String, Long>) {
        val directory = file.absoluteFile.parentFile
        if (!directory.isDirectory && !directory.mkdirs() && !directory.isDirectory) {
            throw IOException("cannot create the directory")
        }
        // The prefix is never shorter than the 3 characters createTempFile needs.
        val temp = File.createTempFile("${file.name}.seen", ".tmp", directory)
        try {
            FileOutputStream(temp).use { out ->
                out.write(HubJson.json.encodeToString(SERIALIZER, list).encodeToByteArray())
                out.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private companion object {
        val SERIALIZER = MapSerializer(String.serializer(), Long.serializer())
    }
}

/** A list in memory: for tests and the fake hub. */
class InMemoryPushSeenStore : PushSeenStore {
    private val list = HashMap<String, Long>()

    override fun markFirst(key: String, until: Instant, now: Instant): Boolean =
        synchronized(list) { PushSeen.mark(list, key, until, now) }
}
