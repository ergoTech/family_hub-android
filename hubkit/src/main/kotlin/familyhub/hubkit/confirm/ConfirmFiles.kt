package familyhub.hubkit.confirm

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Replaces [file] with [bytes] in one step: a crash leaves the old contents or the new ones, never a part. */
@Throws(IOException::class)
internal fun replaceFile(file: File, bytes: ByteArray) {
    val directory = file.absoluteFile.parentFile ?: throw IOException("no directory")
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
