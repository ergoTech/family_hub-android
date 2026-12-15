package familyhub.hubkit.push

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.util.Base64

/**
 * The sealed payload's cipher and padding. The known answers are the vector's (`:vectors`, `PushVectorTest`); the
 * padding and `malformed` cases are those of `fh:ios/HubKit/Tests/HubKitTests/Push/PushOpenerTests.swift` and
 * `fh:internal/notify/seal_test.go` (family-hub v1.11.0).
 */
class PushSealTest {
    private val key = ByteArray(32) { it.toByte() }
    private val json = """{"v":1}""".encodeToByteArray()

    private fun errorOf(open: () -> Unit): PushOpenError = assertThrows(PushOpenException::class.java) { open() }.error

    @Test
    fun paddingAddsAtLeastOneZeroUpToTheBlock() {
        for ((size, padded) in mapOf(0 to 256, 1 to 256, 255 to 256, 256 to 512, 257 to 512)) {
            val out = PushSeal.pad(ByteArray(size) { 1 })
            assertEquals("$size bytes", padded, out.size)
            assertArrayEquals("$size bytes", ByteArray(size) { 1 } + ByteArray(padded - size), out)
        }
    }

    @Test
    fun stripRemovesEveryTrailingZeroAndNoOther() {
        assertArrayEquals(json, PushSeal.strip(PushSeal.pad(json)))
        assertArrayEquals(ByteArray(0), PushSeal.strip(ByteArray(4)))
        assertArrayEquals(ByteArray(0), PushSeal.strip(ByteArray(0)))
        assertArrayEquals(byteArrayOf(0, 1, 0, 2), PushSeal.strip(byteArrayOf(0, 1, 0, 2, 0, 0)))
        assertArrayEquals(byteArrayOf(1, 2), PushSeal.strip(byteArrayOf(1, 2)))
    }

    @Test
    fun everySealTakesANewNonceAndOpens() {
        val a = PushSeal.seal(json, key, "app", "device")
        val b = PushSeal.seal(json, key, "app", "device")
        assertNotEquals(a, b)
        assertNotEquals(a.take(16), b.take(16))
        assertEquals(12 + 256 + 16, Base64.getDecoder().decode(a).size)
        for (s in listOf(a, b)) assertArrayEquals(json, PushSeal.open(s, key, "app", "device"))
    }

    @Test
    fun theKeyTheAppAndTheDeviceAreBound() {
        val s = PushSeal.seal(json, key, "app", "device")
        assertEquals(PushOpenError.CannotOpen, errorOf { PushSeal.open(s, key.reversedArray(), "app", "device") })
        assertEquals(PushOpenError.CannotOpen, errorOf { PushSeal.open(s, key, "app2", "device") })
        assertEquals(PushOpenError.CannotOpen, errorOf { PushSeal.open(s, key, "app", "device2") })
        assertEquals(PushOpenError.CannotOpen, errorOf { PushSeal.open(s, key.copyOf(31), "app", "device") })
    }

    /** The nonce, the ciphertext and the tag are all authenticated. */
    @Test
    fun aChangedByteAnywhereDoesNotOpen() {
        val raw = Base64.getDecoder().decode(PushSeal.seal(json, key, "app", "device"))
        for (i in raw.indices) {
            val changed = raw.copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }
            val s = Base64.getEncoder().encodeToString(changed)
            assertEquals("byte $i", PushOpenError.CannotOpen, errorOf { PushSeal.open(s, key, "app", "device") })
        }
    }

    @Test
    fun onlyPaddedStandardBase64OfANonceAndATagIsRead() {
        // 256 + 28 bytes: the base64 ends in one `=`.
        val s = PushSeal.seal(json, key, "app", "device")
        assertEquals('=', s.last())
        val malformed = mapOf(
            "empty" to "",
            "not base64" to "not base64!",
            "no padding" to s.dropLast(1),
            "a line break" to s.take(76) + "\r\n" + s.drop(76),
            // Of a length the decoder reads: refused by the decoder itself.
            "two line breaks" to s.take(76) + "\r\n\r\n" + s.drop(76),
            "spaces" to "    " + s.drop(4),
            "base64url" to Base64.getUrlEncoder().encodeToString(ByteArray(30) { -1 }),
            "shorter than a nonce and a tag" to Base64.getEncoder().encodeToString(ByteArray(27)),
            "too long" to Base64.getEncoder().encodeToString(ByteArray(9000)),
        )
        for ((name, text) in malformed) {
            assertEquals(name, PushOpenError.Malformed, errorOf { PushSeal.open(text, key, "app", "device") })
        }
        val bare = Base64.getEncoder().encodeToString(ByteArray(28))
        assertEquals("a nonce and a tag", PushOpenError.CannotOpen, errorOf { PushSeal.open(bare, key, "app", "device") })
    }

    @Test
    @OptIn(PushKnownAnswerApi::class)
    fun sealingRefusesAWrongKeyOrNonceSize() {
        assertThrows(IllegalArgumentException::class.java) { PushSeal.seal(json, ByteArray(31), "app", "device") }
        assertThrows(IllegalArgumentException::class.java) { PushSeal.seal(json, key, "app", "device", ByteArray(8)) }
    }
}
