package familyhub.hubkit.sealed

/**
 * Reads the elements of a DER (X.690) encoding one after another, strictly: one-byte tags, definite lengths in their
 * shortest form, and nothing read past the end. It is just enough for a sealing key's SPKI.
 *
 * Ported from `ios/HubKit/Sources/HubKit/Sealed/DER.swift` (family-hub v1.11.0).
 */
internal class DerReader(private val bytes: ByteArray) {
    private var position = 0

    /** Every byte was read. A structure that ends with bytes left over is not the one expected. */
    val isAtEnd: Boolean
        get() = position == bytes.size

    /**
     * Takes the next element, which must carry [tag], and gives a copy of its contents. It gives null, and moves on by
     * nothing, if the element is not there, has another tag or is not DER.
     */
    fun read(tag: Int): ByteArray? {
        var at = position
        if (at >= bytes.size || bytes[at].unsigned() != tag) return null
        at += 1
        if (at >= bytes.size) return null
        var length = bytes[at].unsigned()
        at += 1
        if (length >= 0x80) {
            // The long form: 0x80 + the count of the length's bytes. 0x80 alone is BER's indefinite length, and more
            // than two bytes (64 KiB) is far more than any key here. DER writes no leading zero byte.
            val count = length and 0x7F
            if (count !in 1..2 || bytes.size - at < count || bytes[at].unsigned() == 0) return null
            length = 0
            repeat(count) {
                length = (length shl 8) or bytes[at].unsigned()
                at += 1
            }
            if (length < 0x80) return null // DER writes a length under 128 in the short form
        }
        if (bytes.size - at < length) return null
        position = at + length
        return bytes.copyOfRange(at, at + length)
    }
}

/** DER tags of the universal class used here. */
internal object DerTag {
    const val INTEGER = 0x02
    const val BIT_STRING = 0x03
    const val NULL = 0x05
    const val OBJECT_IDENTIFIER = 0x06
    const val SEQUENCE = 0x30
}

internal fun Byte.unsigned(): Int = toInt() and 0xFF
