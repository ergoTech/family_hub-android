package familyhub.hubkit.sealed

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

// Sealed.seal against the module's side (SealedTestSupport.kt): what seal gives must open with the private key under
// the label of docs/CONTRACT.md, written out by hand, and under no other.
// Ported from ios/HubKit/Tests/HubKitTests/Sealed/SealTests.swift (family-hub v1.11.0).
class SealTest {
    private val to = SealTarget(module = "notes", account = "acc_1", person = "per_1", field = "password")
    private val key = TestKeys.main

    private fun open(value: String, label: String = contractLabel(to, key.sealKey.kid)): String =
        openSealed(value, label, key.sealKey.kid, key.privateKey)

    @Test
    fun givesSealedV1KidAndTheBase64UrlOfA384ByteCiphertext() {
        val value = Sealed.seal("hunter2", key.sealKey, to)
        assertTrue(value.startsWith("sealed.v1.fresh."))
        assertFalse(value.contains("="))
        assertFalse(value.contains("hunter2"))
        val form = SealedForm.parse(value)
        assertEquals("fresh", form.kid)
        assertEquals(384, form.ciphertext.size)
        assertEquals("hunter2", open(value, "fh-sealed/v1|notes|acc_1|per_1|password|fresh"))
    }

    @Test
    fun bindsTheValueToItsModuleAccountPersonFieldAndKey() {
        val value = Sealed.seal("hunter2", key.sealKey, to)
        val kid = key.sealKey.kid
        val targets = listOf(
            to.copy(module = "diary"),
            to.copy(account = "acc_2"),
            to.copy(person = "per_2"),
            to.copy(field = "code"),
        )
        val others = targets.map { contractLabel(it, kid) } +
            listOf(contractLabel(to, "another-key"), contractLabel(to, kid) + " ", "")
        for (label in others) {
            assertThrows("opened under $label", Exception::class.java) { open(value, label) }
        }
        assertEquals("hunter2", open(value))
    }

    @Test
    fun doesNotOpenWithAnotherKey() {
        val value = Sealed.seal("hunter2", key.sealKey, to)
        assertThrows(Exception::class.java) {
            openSealed(value, contractLabel(to, "fresh"), "fresh", TestKeys.other.privateKey)
        }
    }

    @Test
    fun isRandomisedSoTheSameValueSealsDifferentlyEveryTime() {
        val first = Sealed.seal("hunter2", key.sealKey, to)
        val second = Sealed.seal("hunter2", key.sealKey, to)
        assertNotEquals(first, second)
        assertEquals("hunter2", open(first))
        assertEquals("hunter2", open(second))
    }

    @Test
    fun keepsAValueOfEveryLengthUpTo318Bytes() {
        for (length in listOf(0, 1, 2, 31, 32, 33, 63, 64, 65, 255, 256, 285, 286, 287, 316, 317, 318)) {
            val text = String(CharArray(length) { i -> Char(0x21 + i % 94) })
            assertEquals("length $length", text, open(Sealed.seal(text, key.sealKey, to)))
        }
    }

    @Test
    fun keepsAnyTextCountedInUtf8Bytes() {
        val texts = listOf(
            "пароль ✓ 🔑 correct horse",
            "zażółć gęślą jaźń",
            "密码",
            "كلمة السر",
            "я".repeat(159),
            "🔑".repeat(79) + "ab",
            "line one\nline two\ttab " + Char(0) + "nul",
        )
        for (text in texts) {
            assertTrue(text, Sealed.sealedBytes(text) <= Sealed.MAX_SEALED_BYTES)
            assertEquals(text, open(Sealed.seal(text, key.sealKey, to)))
        }
    }

    @Test
    fun refusesAValueOver318BytesOfUtf8() {
        assertEquals(318, Sealed.MAX_SEALED_BYTES)
        assertEquals(2, Sealed.sealedBytes("я"))
        assertEquals(4, Sealed.sealedBytes("🔑"))
        val long = listOf("a".repeat(319), "я".repeat(160), "a".repeat(317) + "я", "🔑".repeat(80))
        for (text in long) {
            assertTrue(Sealed.sealedBytes(text) > 318)
            expectError(SealError.TOO_LONG) { Sealed.seal(text, key.sealKey, to) }
        }
        // As on the web, the length is told before the key is looked at.
        expectError(SealError.TOO_LONG) { Sealed.seal("a".repeat(319), null, to) }
    }

    @Test
    fun encodesALoneSurrogateAsTheWebsTextEncoderDoes() {
        // A Kotlin string may hold a lone UTF-16 surrogate; TextEncoder writes U+FFFD for it, not "?".
        val text = "a" + Char(0xD800) + "b"
        val replacement = "a" + Char(0xFFFD) + "b"
        assertArrayEquals(replacement.toByteArray(), Sealed.utf8(text))
        assertEquals(5, Sealed.sealedBytes(text))
        assertEquals(replacement, open(Sealed.seal(text, key.sealKey, to)))
    }

    @Test
    fun namesTheLabelAsPkgContractSealedDoes() {
        assertEquals("fh-sealed/v1|notes|acc_1|per_1|password|k1", Sealed.label(to, "k1"))
        assertEquals(
            "fh-sealed-form/v1|notes|acc_1|per_1|site_login|password|k1",
            Sealed.label(to.copy(form = "site_login"), "k1"),
        )
        assertEquals("RSA-OAEP-256", Sealed.ALG)
        assertEquals("key", SealError.KEY.reason)
        assertEquals("too_long", SealError.TOO_LONG.reason)
    }

    @Test
    fun sealsToAnyRsa3072KeyNotJustOne() {
        val other = TestKeys.other
        val value = Sealed.seal("hunter2", other.sealKey, to)
        assertTrue(value.startsWith("sealed.v1.fresh."))
        assertEquals("hunter2", openSealed(value, contractLabel(to, "fresh"), "fresh", other.privateKey))
    }

    private fun expectError(expected: SealError, block: () -> Unit) {
        try {
            block()
            fail("no SealException")
        } catch (e: SealException) {
            assertEquals(expected, e.error)
        }
    }
}
