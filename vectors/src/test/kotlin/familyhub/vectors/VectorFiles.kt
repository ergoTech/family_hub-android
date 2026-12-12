package familyhub.vectors

import java.io.File
import java.security.MessageDigest

/** Where the copied vectors live and where the tests write this app's own: system properties set by Gradle. */
object VectorFiles {
    /** The `vectors/` directory: the copies and `SOURCES.md`. */
    val dir: File get() = File(property("familyhub.vectors.dir"))

    /** Where the tests write this app's own vectors. */
    val out: File get() = File(property("familyhub.vectors.out"))

    private fun property(name: String): String =
        checkNotNull(System.getProperty(name)) { "$name is not set: run the tests through Gradle (:vectors:test)" }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
