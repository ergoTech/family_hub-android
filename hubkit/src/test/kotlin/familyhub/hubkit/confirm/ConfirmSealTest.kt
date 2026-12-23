package familyhub.hubkit.confirm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.KeyPair
import java.security.KeyPairGenerator

// Sealing and opening at the edges Go's vector (:vectors, ConfirmVectorTest) does not reach: plaintexts that are no
// bundle or envelope, changed ciphertexts, sizes and the keys' failures.
class ConfirmSealTest {
    private val binding = BundleBinding("https://hub.example.com", "vault", "acc_a", "per_a", "add")
    private val agree = newKeyPair()
    private val bundleKeys = newKeyPair()
    private val receiverKeys = newKeyPair()
    private val signKeys = newKeyPair()
    private val kid = ConfirmFormat.kid(agree.x963())

    private fun KeyPair.agreement() = AgreementKey(x963(), private)

    private fun KeyPair.sign(message: ByteArray) = ConfirmFormat.signatureFromDer(signDer(message))

    private fun signed(ciphertext: ByteArray): DeviceBundle {
        val signature = bundleKeys.sign(DeviceBundle.statement(binding, kid, ciphertext))
        return DeviceBundle.parse(
            DeviceBundle.PREFIX + kid + "." + ConfirmFormat.encode(ciphertext) + "." + ConfirmFormat.encode(signature),
        )
    }

    private fun sealedPlain(plain: ByteArray): ByteArray =
        Hpke.seal(agree.x963(), DeviceBundle.info(binding, kid), ConfirmPlain.pad(plain, DeviceBundle.PADDING))

    private fun open(bundle: DeviceBundle, key: AgreementKey = agree.agreement()) =
        bundle.open(key, bundleKeys.x963(), binding)

    private fun openText(json: String) = open(signed(sealedPlain(json.encodeToByteArray())))

    @Test
    fun aBundleOfGosShapeOpensAndUnknownMembersAreIgnored() {
        val opened = openText("""{"v":1,"values":{"password":"p\u0001 🔑"},"bound":null,"new":[1]}""")
        assertEquals(mapOf("password" to "p\u0001 🔑"), opened.values)
        assertEquals(emptyMap<String, String>(), opened.bound)
    }

    @Test
    fun aPlaintextThatIsNoBundleDoesNotOpen() {
        for (json in listOf(
            "",
            "[]",
            """{"values":{"a":"b"}}""",
            """{"v":2,"values":{"a":"b"}}""",
            """{"v":"1","values":{"a":"b"}}""",
            """{"v":1.0,"values":{"a":"b"}}""",
            """{"v":1}""",
            """{"v":1,"values":{}}""",
            """{"v":1,"values":{"a":1}}""",
            """{"v":1,"values":{"A":"b"}}""",
            """{"v":1,"values":{"a":"b\u0000"}}""",
            """{"v":1,"values":{"a":"\ud800"}}""",
            """{"v":1,"values":{"a":"b","a":"c"}}""",
            """{"v":1,"values":{"a":"b"},"bound":{"1":"x"}}""",
            """{"v":1,"values":{"a":"b"},"bound":[]}""",
            """{"v":1,"values":{"a":"b"}} {}""",
        )) {
            assertRefused(ConfirmError.OPEN, json) { openText(json) }
        }
        assertRefused(ConfirmError.OPEN, "not UTF-8") {
            open(signed(sealedPlain("""{"v":1,"values":{"a":"""".encodeToByteArray() + 0xFF.toByte() + "\"}}".encodeToByteArray())))
        }
    }

    @Test
    fun aChangedCiphertextDoesNotOpenEvenWhenSigned() {
        val sealed = sealedPlain("""{"v":1,"values":{"a":"b"}}""".encodeToByteArray())
        open(signed(sealed))
        // A byte of the encapsulated point (which leaves the curve), of the body and of the tag.
        for (i in listOf(0, 1, ConfirmFormat.ENC_LENGTH, sealed.size - 1)) {
            val changed = sealed.copyOf().also { it[i] = (it[i] + 1).toByte() }
            assertRefused(ConfirmError.OPEN, "byte $i") { open(signed(changed)) }
        }
        // Another point of the curve in the place of enc.
        val moved = receiverKeys.x963() + sealed.copyOfRange(ConfirmFormat.ENC_LENGTH, sealed.size)
        assertRefused(ConfirmError.OPEN) { open(signed(moved)) }
    }

    @Test
    fun aKeyThatCannotAgreeKeepsItsReason() {
        val bundle = signed(sealedPlain("""{"v":1,"values":{"a":"b"}}""".encodeToByteArray()))
        val unusable = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair().private
        val refused = assertThrows(ConfirmException::class.java) {
            open(bundle, AgreementKey(agree.x963(), unusable))
        }
        assertEquals(ConfirmError.OPEN, refused.error)
        assertNotNull(refused.cause as? GeneralSecurityException)
    }

    private fun envelope(value: String, confirm: String = "vault:1") = ConfirmEnvelope(
        confirm = confirm, request = "cmVx", context = "{\"v\":1}", values = mapOf("b" to "2", "a" to value),
        bound = emptyMap(), approvedAt = 1_800_000_000_123,
    )

    private fun ConfirmEnvelope.sealed(signer: KeyPair = signKeys) =
        seal(receiverKeys.x963(), binding.hub, "vault", "rcv", signKeys.x963()) { signer.sign(it) }

    private fun openEnvelope(value: String) =
        ConfirmEnvelope.open(value, receiverKeys.agreement(), binding.hub, "vault", "rcv", "vault:1")

    @Test
    fun anEnvelopeIsPaddedSignedAndOpens() {
        val sealed = envelope("x\"/<\n🔑").sealed()
        val ciphertext = ConfirmFormat.decode(sealed.substringAfterLast('.'))!!
        assertEquals(0, (ciphertext.size - ConfirmFormat.ENC_LENGTH - ConfirmFormat.TAG_LENGTH) % 256)
        val opened = openEnvelope(sealed)
        assertEquals(mapOf("a" to "x\"/<\n🔑", "b" to "2"), opened.values)
        assertEquals(emptyMap<String, String>(), opened.bound)
        assertEquals("cmVx", opened.request)
        assertEquals("{\"v\":1}", opened.context)
        assertEquals(1_800_000_000_123, opened.approvedAt)
        assertEquals(ConfirmFormat.encode(signKeys.x963()), opened.devicePub)
        // A new encapsulation each time.
        assertNotEquals(sealed, envelope("x\"/<\n🔑").sealed())
    }

    @Test
    fun anEnvelopeSignedByAnotherKeyOrOfAnotherConfirmationIsRefused() {
        val forged = envelope("1").sealed(signer = newKeyPair())
        assertRefused(ConfirmError.SIGNATURE) { openEnvelope(forged) }
        // Sealed with the info of "vault:1" but naming another confirmation, which seal() cannot make.
        val kid = ConfirmFormat.kid(receiverKeys.x963())
        val plain = ConfirmPlain.json(envelope("1", confirm = "vault:2"))
        val info = ConfirmEnvelope.info(binding.hub, "vault", "rcv", kid, "vault:1")
        val other = Hpke.seal(receiverKeys.x963(), info, ConfirmPlain.pad(plain, ConfirmEnvelope.PADDING))
        assertRefused(ConfirmError.OPEN) {
            openEnvelope(ConfirmEnvelope.PREFIX + kid + "." + ConfirmFormat.encode(other))
        }
    }

    @Test
    fun anEnvelopeAboveItsLimitIsTooLarge() {
        // The plaintext grows by one byte with each character of the value: find the longest that fits.
        val overhead = ConfirmPlain.json(
            envelope("").let {
                ConfirmEnvelope(
                    it.confirm, it.request, it.context, it.values, it.bound, it.approvedAt,
                    devicePub = ConfirmFormat.encode(signKeys.x963()), sig = ConfirmFormat.encode(ByteArray(64)),
                )
            },
        ).size
        val fits = ConfirmEnvelope.MAX_PLAIN - overhead
        val longest = envelope("a".repeat(fits)).sealed()
        assertEquals("a".repeat(fits), openEnvelope(longest).values["a"])
        assertEquals(ConfirmFormat.kid(receiverKeys.x963()), ConfirmEnvelope.kid(longest))
        assertRefused(ConfirmError.TOO_LARGE) { envelope("a".repeat(fits + 1)).sealed() }
    }

    @Test
    fun aReceiverKeyThatIsNoneIsRefused() {
        val notAPoint = receiverKeys.x963().also { it[64] = (it[64] + 1).toByte() }
        assertRefused(ConfirmError.KEY) {
            envelope("1").seal(notAPoint, binding.hub, "vault", "rcv", signKeys.x963()) { signKeys.sign(it) }
        }
    }
}
