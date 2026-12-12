package familyhub.hubkit.sealed

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// DerReader, the strict DER behind the key checks: each rule of a length on its own.
// Ported from ios/HubKit/Tests/HubKitTests/Sealed/DERReaderTests.swift (family-hub v1.11.0).
class DerReaderTest {
    /** An OCTET STRING (tag 0x04) of [count] bytes with its length written as [header] says. */
    private fun element(header: IntArray, count: Int): ByteArray =
        byteArrayOf(0x04) + header.map { it.toByte() }.toByteArray() + ByteArray(count) { 0xAB.toByte() }

    @Test
    fun readsTheShortAndTheShortestLongForms() {
        val cases = listOf(
            intArrayOf(0x00) to 0,
            intArrayOf(0x7F) to 127,
            intArrayOf(0x81, 0x80) to 128,
            intArrayOf(0x81, 0xFF) to 255,
            intArrayOf(0x82, 0x01, 0x00) to 256,
            intArrayOf(0x82, 0x01, 0xA2) to 418,
        )
        for ((header, count) in cases) {
            val reader = DerReader(element(header, count))
            assertEquals(header.contentToString(), count, reader.read(0x04)?.size)
            assertTrue(reader.isAtEnd)
        }
    }

    @Test
    fun refusesEveryOtherLength() {
        val refused = listOf(
            "the long form for a length under 128" to element(intArrayOf(0x81, 0x7F), 127),
            "a leading zero byte in a long form" to element(intArrayOf(0x82, 0x00, 0x90), 144),
            "a leading zero byte for a length under 128" to element(intArrayOf(0x82, 0x00, 0x05), 5),
            "the indefinite length" to element(intArrayOf(0x80), 3) + byteArrayOf(0x00, 0x00),
            "three length bytes" to element(intArrayOf(0x83, 0x01, 0x00, 0x00), 65536),
            "a length past the end" to element(intArrayOf(0x05), 4),
            "a long form cut short" to byteArrayOf(0x04, 0x82.toByte(), 0x01),
            "no length" to byteArrayOf(0x04),
            "nothing" to byteArrayOf(),
        )
        for ((why, bytes) in refused) {
            assertNull(why, DerReader(bytes).read(0x04))
        }
    }

    @Test
    fun movesOnOnlyPastAnElementItRead() {
        val reader = DerReader(byteArrayOf(0x05, 0x00, 0x04, 0x01, 0x2A))
        assertNull("another tag", reader.read(0x04))
        assertArrayEquals(byteArrayOf(), reader.read(0x05))
        assertFalse(reader.isAtEnd)
        assertArrayEquals(byteArrayOf(0x2A), reader.read(0x04))
        assertTrue(reader.isAtEnd)
        assertNull(reader.read(0x04))
    }

    @Test
    fun readsATagWithItsTopBitSet() {
        // A tag over 0x7F is compared as the unsigned byte, not as a negative one.
        val reader = DerReader(byteArrayOf(0xA0.toByte(), 0x01, 0x07))
        assertNull(reader.read(0x20))
        assertArrayEquals(byteArrayOf(0x07), reader.read(0xA0))
        assertTrue(reader.isAtEnd)
    }
}
