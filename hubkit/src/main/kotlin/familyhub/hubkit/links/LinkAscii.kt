package familyhub.hubkit.links

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Byte-level helpers for ASCII text (`LinkASCII` in HubLink.swift).
 *
 * Bytes are Kotlin's signed `Byte`: every non-ASCII byte is negative, so it never passes a range check below.
 */
internal object LinkAscii {
    const val COLON: Byte = 0x3A
    const val SLASH: Byte = 0x2F
    const val QUESTION: Byte = 0x3F
    const val HASH: Byte = 0x23
    const val AMPERSAND: Byte = 0x26
    const val EQUALS: Byte = 0x3D
    const val AT: Byte = 0x40
    const val DOT: Byte = 0x2E
    const val HYPHEN: Byte = 0x2D
    const val ZERO: Byte = 0x30
    const val PERCENT: Byte = 0x25
    const val UNDERSCORE: Byte = 0x5F
    const val LEFT_BRACKET: Byte = 0x5B
    const val RIGHT_BRACKET: Byte = 0x5D

    fun isVisible(byte: Byte): Boolean = byte in 0x21..0x7E

    /** `/`, `?` or `#`: the end of a URL's authority. */
    fun endsAuthority(byte: Byte): Boolean = byte == SLASH || byte == QUESTION || byte == HASH

    /** `?` or `#`: the end of a URL's path. */
    fun endsPath(byte: Byte): Boolean = byte == QUESTION || byte == HASH

    fun isLetter(byte: Byte): Boolean = byte in 0x41..0x5A || byte in 0x61..0x7A

    fun isDigit(byte: Byte): Boolean = byte in 0x30..0x39

    fun isBase64Url(byte: Byte): Boolean = isLetter(byte) || isDigit(byte) || byte == HYPHEN || byte == UNDERSCORE

    fun lowercased(byte: Byte): Byte = if (byte in 0x41..0x5A) (byte + 0x20).toByte() else byte

    /** The bytes `[from, to)` with ASCII letters lowercased, as text. Other bytes are kept. */
    fun lowercased(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): String {
        val out = ByteArray(to - from) { lowercased(bytes[from + it]) }
        return out.decodeToString()
    }

    /** The first index in `[from, to)` whose byte matches, else -1. */
    inline fun indexOf(bytes: ByteArray, from: Int, to: Int, predicate: (Byte) -> Boolean): Int {
        for (i in from until to) if (predicate(bytes[i])) return i
        return -1
    }

    /** The first index in `[from, to)` where `needle` starts, else -1. */
    fun indexOf(bytes: ByteArray, needle: ByteArray, from: Int = 0, to: Int = bytes.size): Int {
        if (needle.isEmpty()) return from
        var i = from
        while (i + needle.size <= to) {
            var match = true
            for (j in needle.indices) {
                if (bytes[i + j] != needle[j]) {
                    match = false
                    break
                }
            }
            if (match) return i
            i++
        }
        return -1
    }

    /** Whether the bytes `[from, to)` are exactly `expected`'s UTF-8 bytes. */
    fun equalsText(bytes: ByteArray, from: Int, to: Int, expected: String): Boolean {
        val other = expected.encodeToByteArray()
        if (to - from != other.size) return false
        for (i in other.indices) if (bytes[from + i] != other[i]) return false
        return true
    }

    /**
     * The bytes `[from, to)` with each `%HH` replaced by its byte, read as UTF-8; null when a `%` is not followed by
     * two hex digits or the result is not valid UTF-8 (Foundation's `removingPercentEncoding`). `+` stays `+`.
     */
    fun percentDecoded(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): String? {
        val out = ByteArray(to - from)
        var n = 0
        var i = from
        while (i < to) {
            val byte = bytes[i]
            if (byte == PERCENT) {
                if (i + 2 >= to) return null
                val high = hexValue(bytes[i + 1])
                val low = hexValue(bytes[i + 2])
                if (high < 0 || low < 0) return null
                out[n++] = ((high shl 4) or low).toByte()
                i += 3
            } else {
                out[n++] = byte
                i++
            }
        }
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(out, 0, n)).toString()
        } catch (_: CharacterCodingException) {
            null
        }
    }

    private fun hexValue(byte: Byte): Int = when (byte) {
        in 0x30..0x39 -> byte - 0x30
        in 0x41..0x46 -> byte - 0x41 + 10
        in 0x61..0x66 -> byte - 0x61 + 10
        else -> -1
    }

    /**
     * `text` without white space and newlines at either end, as Foundation's
     * `trimmingCharacters(in: .whitespacesAndNewlines)` does: U+0009 to U+000D, U+0085 and the Unicode separators
     * (`Zs`, `Zl`, `Zp`).
     */
    fun trimmedWhitespaceAndNewlines(text: String): String {
        var start = 0
        var end = text.length
        while (start < end && isWhitespaceOrNewline(text[start])) start++
        while (end > start && isWhitespaceOrNewline(text[end - 1])) end--
        return text.substring(start, end)
    }

    private fun isWhitespaceOrNewline(char: Char): Boolean {
        if (char in '\u0009'..'\u000D' || char == '\u0085') return true
        val type = Character.getType(char)
        return type == Character.SPACE_SEPARATOR.toInt() ||
            type == Character.LINE_SEPARATOR.toInt() ||
            type == Character.PARAGRAPH_SEPARATOR.toInt()
    }
}
