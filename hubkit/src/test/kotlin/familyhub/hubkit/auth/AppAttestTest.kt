package familyhub.hubkit.auth

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** The app's proof at the app connect exchange (`gk:docs/NATIVE.md` v0.13.0, "Android Key Attestation"). */
class AppAttestTest {
    private val code = "A".repeat(43)
    private val verifier = "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"

    /** The expected value is `shasum -a 256` of the four lines, the last one without a line end. */
    @Test
    fun theHashIsOverTheContextTheHubTheCodeAndTheVerifier() {
        val hash = AppAttest.clientDataHash("https://hub.example.org", code, verifier)
        assertEquals("d56c03c09b6f044654614d45426df1b82403a8b0f48c814e177a485457ab269e", hash.joinToString("") { "%02x".format(it) })
    }

    @Test
    fun theHashNamesOneHubOneCodeAndOneVerifier() {
        val hashes = listOf(
            AppAttest.clientDataHash("https://hub.example.org", code, verifier),
            AppAttest.clientDataHash("https://hub.example.net", code, verifier),
            AppAttest.clientDataHash("https://hub.example.org", "B".repeat(43), verifier),
            AppAttest.clientDataHash("https://hub.example.org", code, "B".repeat(43)),
        )
        assertEquals(4, hashes.map { it.toList() }.toSet().size)
    }

    /** base64url and not base64, no padding, the key's certificate first. */
    @Test
    fun theChainIsWrittenInItsOrder() {
        val chain = KeyAttestation(listOf(byteArrayOf(-1, -2, -1), byteArrayOf(-5), byteArrayOf(1, 2)))
        assertEquals(listOf("__7_", "-w", "AQI"), chain.wireChain)
        assertArrayEquals(byteArrayOf(-1, -2, -1), chain.chain.first())
        assertEquals("KeyAttestation(3 certificates)", chain.toString())
    }

    @Test
    fun aDeviceWithoutAttestationSaysSo() {
        assertEquals(false, AppAttester.None.isSupported())
        val e = assertThrows(AppAttestException::class.java) { AppAttester.None.attest(ByteArray(32)) }
        assertEquals(AppAttestError.UNSUPPORTED, e.error)
    }
}
