package familyhub.hubkit.android

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import familyhub.hubkit.auth.AppAttest
import familyhub.hubkit.auth.AppAttestError
import familyhub.hubkit.auth.AppAttestException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.security.KeyStore
import java.security.cert.X509Certificate

/**
 * [KeystoreAppAttester] on a device's own Keystore: the chain's order, the challenge in the key's certificate, and no key
 * left behind. An emulator has a software Keystore, so its chain is one no hub accepts; what it holds is made the same way
 * (`gk:docs/NATIVE.md`, "Android Key Attestation").
 *
 * With the argument `printChain` it logs the chain in PEM under the tag `fh-attest`, to hand to the gatekeeper's code.
 */
class KeystoreAppAttesterTest {
    private val attester = KeystoreAppAttester(softwareKeys = true, alias = ALIAS)
    private val hash = AppAttest.clientDataHash("https://hub.example.org", "A".repeat(43), "B".repeat(43))
    private val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @After
    fun tearDown() = keyStore.deleteEntry(ALIAS)

    @Test
    fun theKeysCertificateComesFirstAndHoldsTheHash() {
        val chain = attester.attest(hash).chain.map(::certificate)
        assertTrue("${chain.size} certificates", chain.size in 2..6)
        for ((child, parent) in chain.zipWithNext()) {
            assertEquals(child.issuerX500Principal, parent.subjectX500Principal)
            child.verify(parent.publicKey)
        }
        assertNotNull("the key's certificate has the extension", chain.first().getExtensionValue(EXTENSION))
        assertArrayEquals(hash, challenge(chain.first()))
        if (InstrumentationRegistry.getArguments().getString("printChain") != null) {
            for (certificate in chain) {
                val base64 = java.util.Base64.getEncoder().encodeToString(certificate.encoded)
                Log.i("fh-attest", base64)
            }
        }
    }

    @Test
    fun noKeyIsLeftBehind() {
        attester.attest(hash)
        assertFalse(keyStore.containsAlias(ALIAS))
        KeystoreAppAttester(alias = ALIAS).isSupported()
        assertFalse(keyStore.containsAlias(ALIAS))
        // A challenge the Keystore takes nowhere: longer than the 128 bytes it allows.
        val e = assertThrows(AppAttestException::class.java) { attester.attest(ByteArray(4096)) }
        assertEquals(AppAttestError.UNSUPPORTED, e.error)
        assertFalse(keyStore.containsAlias(ALIAS))
    }

    @Test
    fun everyAttestationIsOfANewKey() {
        val first = certificate(attester.attest(hash).chain.first()).publicKey
        val second = certificate(attester.attest(hash).chain.first()).publicKey
        assertFalse(first.encoded.contentEquals(second.encoded))
    }

    @Test
    fun anEmulatorHasNoSecureHardware() {
        assumeTrue(android.os.Build.HARDWARE in setOf("ranchu", "goldfish"))
        assertFalse(KeystoreAppAttester(alias = ALIAS).isSupported())
        assertTrue("a debug build tries all the same", attester.isSupported())
    }

    private fun certificate(der: ByteArray): X509Certificate =
        java.security.cert.CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

    /**
     * `attestationChallenge`, the fifth element of the extension's KeyDescription: after two pairs of a version and a
     * security level.
     */
    private fun challenge(certificate: X509Certificate): ByteArray {
        val extension = Der(certificate.getExtensionValue(EXTENSION)).next()
        val description = Der(Der(extension).next())
        repeat(4) { description.next() }
        return description.next()
    }

    /** Reads DER values one after another: each call answers the next one's content. Enough for tags below 31. */
    private class Der(private val bytes: ByteArray) {
        private var at = 0

        fun next(): ByteArray {
            at += 1
            var length = bytes[at++].toInt() and 0xFF
            if (length >= 0x80) {
                val count = length and 0x7F
                length = 0
                repeat(count) { length = (length shl 8) or (bytes[at++].toInt() and 0xFF) }
            }
            return bytes.copyOfRange(at, at + length).also { at += length }
        }
    }

    private companion object {
        const val ALIAS = "fh.test.appconnect"
        const val EXTENSION = "1.3.6.1.4.1.11129.2.1.17"
    }
}
