package familyhub.hubkit.icons

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/**
 * Module icons by content hash, in memory and on disk. The hash is the hub's ([PngCheck.hash]): the bytes under a hash
 * never change, so an entry never goes stale, and since every entry is checked against its hash, hubs can share the
 * cache. Only icons that pass [PngCheck] are kept or returned.
 *
 * Ported from `IconCache` in `fh:ios/HubKit/Sources/HubKit/Icons/ModuleIcons.swift` (family-hub v1.11.0). The methods
 * read and write files: call them off the main thread. They are safe to call from several threads.
 *
 * The arrays go in and out as copies: a caller cannot change what the cache serves (Swift's `Data` is a value).
 *
 * What is on disk is not trusted either: a file larger than [PngCheck.MAX_BYTES] is dropped without being read, and one
 * whose bytes do not match its name or do not pass [PngCheck] is deleted.
 *
 * @param directory where the PNGs go (`<hash>.png`); null keeps them in memory only. The app passes a folder in its
 *   cache directory (`AndroidIcons.cache` in `:hubkit-android`).
 * @param memoryLimit how many icons to hold in memory.
 */
class IconCache(private val directory: File?, memoryLimit: Int = DEFAULT_MEMORY_LIMIT) {
    private val memoryLimit = maxOf(1, memoryLimit)
    private val lock = Any()

    // Insertion order: the oldest entry goes first, as in the Swift cache.
    private val memory = LinkedHashMap<String, ByteArray>()

    /** The icon with this hash, from memory or disk; null when not cached (or the file no longer checks out). */
    fun icon(hash: String): ByteArray? {
        if (!isHash(hash)) return null
        synchronized(lock) {
            memory[hash]?.let { return it.copyOf() }
            val file = file(hash) ?: return null
            val data = read(file) ?: return null
            if (PngCheck.hash(data) != hash || !PngCheck.isValid(data)) {
                file.delete()
                return null
            }
            remember(hash, data)
            return data.copyOf()
        }
    }

    /** Keeps [data] under its hash, if it is a valid icon; returns whether it was kept. */
    fun store(data: ByteArray): Boolean {
        if (!PngCheck.isValid(data)) return false
        val hash = PngCheck.hash(data)
        // A copy, so that the caller changing its array cannot change what is served under the hash.
        val kept = data.copyOf()
        synchronized(lock) {
            remember(hash, kept)
            file(hash)?.let { write(it, kept) }
        }
        return true
    }

    /** Empties the memory and the disk cache. */
    fun clear() {
        synchronized(lock) {
            memory.clear()
            directory?.deleteRecursively()
        }
    }

    private fun file(hash: String): File? = directory?.let { File(it, "$hash.png") }

    private fun remember(hash: String, data: ByteArray) {
        memory[hash] = data
        while (memory.size > memoryLimit) {
            val oldest = memory.keys.first()
            memory.remove(oldest)
        }
    }

    /** The file's bytes, or null when there is none, it is too large to be an icon, or it cannot be read. */
    private fun read(file: File): ByteArray? {
        return try {
            if (!file.isFile) return null
            if (file.length() > PngCheck.MAX_BYTES) {
                file.delete()
                return null
            }
            file.readBytes()
        } catch (_: IOException) {
            null
        }
    }

    /** Writes atomically (a temporary file, then a move): a reader never sees half an icon. A failure is not fatal. */
    private fun write(file: File, data: ByteArray) {
        val dir = file.parentFile ?: return
        val temp = File(dir, "${file.name}.${UUID.randomUUID()}.tmp")
        try {
            dir.mkdirs()
            temp.writeBytes(data)
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            temp.delete()
        }
    }

    companion object {
        const val DEFAULT_MEMORY_LIMIT = 64

        /** True for a hash the hub could have made: 16 lowercase hex characters. */
        fun isHash(s: String): Boolean = s.length == HASH_LENGTH && s.all { it in '0'..'9' || it in 'a'..'f' }

        private const val HASH_LENGTH = 16
    }
}
