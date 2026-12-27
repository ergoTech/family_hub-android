package familyhub.vectors.confirm

import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.sealed.hex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// Go's vector of confirmations (fh:docs/snippets/confirm-vector.json): what HubKit computes, verifies, opens and
// refuses of it. A refusal of another binding is checked twice, as Go does: by the signature, and by the HPKE info.
// Its `mint` (v1.21.0: a password the phone makes) is not read here yet: this app approves none (T8.4).
// Ported from ios/HubKit/Tests/HubKitTests/Confirm/ConfirmVectorTests.swift (family-hub v1.11.0).
class ConfirmVectorTest {
    private val v = ConfirmVector()

    private fun assertRefused(error: ConfirmError, name: String, block: () -> Unit) {
        assertEquals(name, error, assertThrows(name, ConfirmException::class.java) { block() }.error)
    }

    /** SOURCES.md holds the copy's SHA-256 and VectorSourcesTest compares it; without the row nothing would. */
    @Test
    fun theCopyIsPinned() {
        assertTrue(java.io.File("SOURCES.md").readLines().any { it.startsWith("| `confirm/confirm-vector.json` |") })
    }

    @Test
    fun theKeysIdsAndFingerprintsAreKotlins() {
        assertEquals(5, v.keys.size)
        for (name in v.keys.keys) {
            val key = v.public(name)
            assertEquals(name, v.keys.obj(name).text("kid"), ConfirmFormat.kid(key))
            assertEquals(name, v.keys.obj(name).text("fingerprint"), ConfirmFormat.fingerprint(key))
            // The private scalar is this key's: what it signs verifies.
            val message = name.encodeToByteArray()
            ConfirmFormat.verify(key, message, v.sign(name, message))
        }
        assertEquals("YWKM KTLR HZN7 PWC2", ConfirmFormat.fingerprint(v.public("receiver_identity")))
    }

    @Test
    fun theTupleIsGos() {
        val fields = (v.json.obj("tuple").getValue("fields") as JsonArray).map { (it as JsonPrimitive).content }
        assertEquals("00000002666800000000000000095a6fc3ab20f09f9491", v.json.obj("tuple").text("hex"))
        assertEquals(v.json.obj("tuple").text("hex"), ConfirmFormat.tuple(fields).hex())
    }

    @Test
    fun theDeviceKeysProofVerifiesAndBindsTheDevice() {
        val d = v.json.obj("device_keys")
        val sign = ConfirmFormat.decodeKey(d.obj("keys").text("sign"))
        val agree = ConfirmFormat.decodeKey(d.obj("keys").text("agree"))
        val proof = ConfirmFormat.decode(d.obj("keys").text("proof"))!!
        val statement = ConfirmCrypto.keysStatement(v.hub, d.text("device"), sign, agree)
        assertEquals(d.text("statement"), ConfirmFormat.encode(statement))
        ConfirmFormat.verify(sign, statement, proof)
        assertRefused(ConfirmError.SIGNATURE, "the proof binds the device") {
            ConfirmFormat.verify(sign, ConfirmCrypto.keysStatement(v.hub, "dAlice-iPhone-000002", sign, agree), proof)
        }
    }

    @Test
    fun theBundleVerifiesWithItsKeyAndBindingOnlyAndItsExpectChecks() {
        val bundle = DeviceBundle.parse(v.bundle.text("value"))
        val bundleKey = v.public("device_bundle")
        assertEquals(ConfirmFormat.kid(v.public("device_agree")), bundle.kid)
        assertEquals(v.bundle.text("info"), ConfirmFormat.encode(DeviceBundle.info(v.binding, bundle.kid)))
        assertEquals(
            v.bundle.text("statement"),
            ConfirmFormat.encode(DeviceBundle.statement(v.binding, bundle.kid, bundle.ciphertext)),
        )
        bundle.verify(bundleKey, v.binding)
        assertRefused(ConfirmError.SIGNATURE, "the bundle key, not the signing key") {
            bundle.verify(v.public("device_sign"), v.binding)
        }

        val refusals = v.json.objects("bundle_refusals")
        assertEquals(5, refusals.size)
        for (r in refusals) {
            val other = v.binding.copy(
                hub = r.textOrNull("hub") ?: v.hub,
                module = r.textOrNull("module") ?: v.module,
                account = r.textOrNull("acc") ?: v.binding.account,
                person = r.textOrNull("person") ?: v.binding.person,
                form = r.textOrNull("form") ?: v.binding.form,
            )
            assertRefused(ConfirmError.SIGNATURE, r.text("name")) { bundle.verify(bundleKey, other) }
            assertRefused(ConfirmError.SIGNATURE, r.text("name")) {
                bundle.open(v.agreement("device_agree"), bundleKey, other)
            }
            // Signed for the other binding by the phone itself, it still does not open: the HPKE info binds it too.
            val signature = v.sign("device_bundle", DeviceBundle.statement(other, bundle.kid, bundle.ciphertext))
            val resigned = DeviceBundle.parse(
                v.bundle.text("value").substringBeforeLast('.') + "." + ConfirmFormat.encode(signature),
            )
            assertRefused(ConfirmError.OPEN, r.text("name")) {
                resigned.open(v.agreement("device_agree"), bundleKey, other)
            }
        }

        val bound = v.bundle.obj("plain").obj("bound").texts()
        assertTrue(ConfirmCrypto.expectHolds(v.login.obj("item").item().bundle!!.expect, bound))
        val expectRefusals = v.json.objects("expect_refusals")
        assertEquals(3, expectRefusals.size)
        for (expect in expectRefusals) assertFalse("$expect", ConfirmCrypto.expectHolds(expect.texts(), bound))
    }

    @Test
    fun theBundleOpensWithTheAgreeKey() {
        val bundle = DeviceBundle.parse(v.bundle.text("value"))
        val bundleKey = v.public("device_bundle")
        val opened = bundle.open(v.agreement("device_agree"), bundleKey, v.binding)
        assertEquals(v.bundle.obj("plain").obj("values").texts(), opened.values)
        assertEquals(v.bundle.obj("plain").obj("bound").texts(), opened.bound)
        assertRefused(ConfirmError.UNKNOWN_KEY, "sealed to another key") {
            bundle.open(v.agreement("receiver_key"), bundleKey, v.binding)
        }
        assertRefused(ConfirmError.SIGNATURE, "not the bundle key") {
            bundle.open(v.agreement("device_agree"), v.public("device_sign"), v.binding)
        }
    }

    @Test
    fun forgedBundlesAreRefused() {
        val forged = v.json.objects("forged_bundles")
        assertEquals(6, forged.size)
        for (f in forged) {
            val name = f.text("name")
            when (f.text("error")) {
                "format" -> assertRefused(ConfirmError.FORMAT, name) { DeviceBundle.parse(f.text("value")) }
                "signature" -> {
                    // Of a bundle's shape, so the hub takes it: only the signature tells it apart.
                    val bundle = DeviceBundle.parse(f.text("value"))
                    assertRefused(ConfirmError.SIGNATURE, name) {
                        bundle.verify(v.public("device_bundle"), v.binding)
                    }
                    assertRefused(ConfirmError.SIGNATURE, name) {
                        bundle.open(v.agreement("device_agree"), v.public("device_bundle"), v.binding)
                    }
                }
                else -> error("$name: unknown error ${f.text("error")}")
            }
        }
    }

    @Test
    fun theReceiversKeyChecksForItsModuleAndTimeOnly() {
        val r = v.json.obj("receiver_key").obj("receiver").receiver()
        val key = ConfirmFormat.decodeKey(r.key)
        assertEquals(
            v.json.obj("receiver_key").text("statement"),
            ConfirmFormat.encode(ConfirmCrypto.receiverKeyStatement(v.hub, v.module, r.id, key, r.keyExp, r.keyNonce)),
        )
        val now = Instant.ofEpochSecond(v.now)
        val checked = ConfirmCrypto.checkReceiverKey(v.hub, v.module, r, now)
        assertArrayEquals(v.public("receiver_identity"), checked.identity)
        assertArrayEquals(v.public("receiver_key"), checked.key)
        assertRefused(ConfirmError.SIGNATURE, "another module") {
            ConfirmCrypto.checkReceiverKey(v.hub, "notes", r, now)
        }
        for (at in listOf(r.keyExp, r.keyExp - 3601)) {
            assertRefused(ConfirmError.KEY, "at $at") {
                ConfirmCrypto.checkReceiverKey(v.hub, v.module, r, Instant.ofEpochSecond(at))
            }
        }
    }

    @Test
    fun theRequestTuplesAndHashesAreGos() {
        for (it in listOf(v.login, v.show)) {
            val item = it.obj("item").item()
            assertEquals(
                item.id, it.text("request_tuple"),
                ConfirmFormat.encode(ConfirmCrypto.requestTuple(v.hub, v.module, item)),
            )
            assertEquals(
                item.id, it.text("request_hash"),
                ConfirmFormat.encode(ConfirmCrypto.requestHash(v.hub, v.module, item)),
            )
        }
    }

    @Test
    fun theEnvelopesInfoAndStatementAreGosAndItsSignatureVerifies() {
        val e = v.json.obj("envelope")
        val plain = e.obj("plain")
        val item = v.login.obj("item").item()
        val kid = ConfirmFormat.kid(v.public("receiver_key"))
        assertEquals(kid, ConfirmEnvelope.kid(e.text("value")))
        assertEquals(
            e.text("info"), ConfirmFormat.encode(ConfirmEnvelope.info(v.hub, v.module, "rcv_mac_1", kid, item.id)),
        )
        val envelope = ConfirmEnvelope(
            confirm = plain.text("confirm"), request = plain.text("request"), context = plain.text("context"),
            values = plain.obj("values").texts(), bound = plain.obj("bound").texts(),
            approvedAt = plain.number("approved_at"),
        )
        val statement = envelope.statement(v.hub, v.module, "rcv_mac_1", kid)
        assertEquals(e.text("statement"), ConfirmFormat.encode(statement))
        assertEquals(v.login.text("request_hash"), envelope.request)
        ConfirmFormat.verify(
            ConfirmFormat.decodeKey(plain.text("device_pub")), statement, ConfirmFormat.decode(plain.text("sig"))!!,
        )
    }

    @Test
    fun theEnvelopeOpensForItsReceiverAndConfirmationOnly() {
        val e = v.json.obj("envelope")
        val plain = e.obj("plain")
        val id = v.login.obj("item").item().id
        fun open(
            key: String = "receiver_key",
            hub: String = v.hub,
            module: String = v.module,
            receiver: String = "rcv_mac_1",
            confirm: String = id,
        ) = ConfirmEnvelope.open(e.text("value"), v.agreement(key), hub, module, receiver, confirm)

        val envelope = open()
        assertEquals(plain.text("confirm"), envelope.confirm)
        assertEquals(plain.text("request"), envelope.request)
        assertEquals(plain.text("context"), envelope.context)
        assertEquals(plain.obj("values").texts(), envelope.values)
        assertEquals(plain.obj("bound").texts(), envelope.bound)
        assertEquals(plain.number("approved_at"), envelope.approvedAt)
        assertEquals(plain.text("device_pub"), envelope.devicePub)
        assertEquals(plain.text("sig"), envelope.sig)

        val refusals = v.json.objects("envelope_refusals")
        assertEquals(4, refusals.size)
        for (r in refusals) {
            assertRefused(ConfirmError.OPEN, r.text("name")) {
                open(
                    hub = r.textOrNull("hub") ?: v.hub, module = r.textOrNull("module") ?: v.module,
                    receiver = r.textOrNull("receiver") ?: "rcv_mac_1", confirm = r.textOrNull("confirm") ?: id,
                )
            }
        }
        assertRefused(ConfirmError.UNKNOWN_KEY, "another key") { open(key = "receiver_identity") }
    }

    @Test
    fun theDecisionsVerifyAndTheTamperedOnesDoNot() {
        for ((it, name) in listOf(v.login to "approval", v.show to "show_approval", v.login to "mismatch")) {
            val result = v.json.obj(name).obj("result")
            val request = ConfirmFormat.decode(it.text("request_hash"))!!
            assertEquals(
                name, v.json.obj(name).text("statement"), ConfirmFormat.encode(decisionStatement(result, request)),
            )
            assertTrue(name, answerVerifies(v.hub, v.module, it.obj("item").item(), result))
        }
        val refusals = v.json.objects("decision_refusals")
        assertEquals(5, refusals.size)
        refusals.forEachIndexed { i, result ->
            assertFalse("refusal $i", answerVerifies(v.hub, v.module, v.login.obj("item").item(), result))
        }
    }
}
