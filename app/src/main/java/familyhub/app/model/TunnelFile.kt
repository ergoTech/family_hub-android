package familyhub.app.model

import android.content.ContentResolver
import android.net.Uri
import familyhub.hubkit.models.TunnelLimits
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The profile's file: a .conf is plain text; anything else that reads as UTF-8 text is offered to the hub, which says what
 * is wrong with it (`TunnelFile` of `fh:ios/FamilyHub/UI/Tunnel/TunnelPage.swift`, family-hub v1.23.0). The file holds a
 * private key: nothing here logs it, and what a failure says is dropped (a provider's message may name the file).
 */
sealed interface TunnelFile {
    /** The profile's text. It holds a private key, so it never prints itself. */
    class Text(val conf: String) : TunnelFile {
        override fun toString(): String = "Text(<redacted>)"
    }

    /** Larger than the hub takes ([TunnelLimits.MAX_PROFILE_BYTES]): no profile. */
    data object TooLarge : TunnelFile

    /** No text, or a file that could not be read. */
    data object Unreadable : TunnelFile

    companion object {
        /** What the system's picker offers: a .conf has no type of its own, so each provider names it as it likes. */
        val TYPES: Array<String> = arrayOf("*/*")

        /** Reads the document the person picked. */
        suspend fun read(resolver: ContentResolver, uri: Uri): TunnelFile = withContext(Dispatchers.IO) {
            try {
                resolver.openInputStream(uri)?.use(::read) ?: Unreadable
            } catch (_: Exception) {
                // The provider's own failure (gone, refused, no network): a file that cannot be read, whatever it threw.
                Unreadable
            }
        }

        /** Reads no more than a byte past the limit, whatever size the file says it has. */
        fun read(input: InputStream): TunnelFile {
            val buffer = ByteArray(TunnelLimits.MAX_PROFILE_BYTES + 1)
            try {
                var size = 0
                while (size < buffer.size) {
                    val n = input.read(buffer, size, buffer.size - size)
                    if (n < 0) break
                    size += n
                }
                return if (size == buffer.size) TooLarge else text(buffer, size)
            } finally {
                buffer.fill(0)
            }
        }

        private fun text(bytes: ByteArray, size: Int): TunnelFile {
            if (size == 0 || (0 until size).any { bytes[it] == 0.toByte() }) return Unreadable
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
            return try {
                Text(decoder.decode(ByteBuffer.wrap(bytes, 0, size)).toString())
            } catch (_: CharacterCodingException) {
                Unreadable
            }
        }
    }
}
