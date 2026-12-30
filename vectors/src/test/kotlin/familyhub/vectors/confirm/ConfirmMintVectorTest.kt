package familyhub.vectors.confirm

import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.PasswordGenerator
import familyhub.hubkit.confirm.PasswordRulesException
import familyhub.hubkit.confirm.RandomSource
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Go's vectors of a mint: docs/snippets/generate-vector.json (the generator from a known byte stream) and the `mint` of
// docs/snippets/confirm-vector.json (the item's request tuple and hash, the bundle the phone made and its binding, the
// envelope, the v2 decisions and the answers a module refuses). Kotlin makes every deterministic part itself and opens
// and verifies the rest.
// Ported from ios/HubKit/Tests/HubKitTests/Confirm/ConfirmMintVectorTests.swift (family-hub v1.23.0).
class ConfirmMintVectorTest {
    private val v = ConfirmVector()
    private val m = v.json.obj("mint")
    private val item = m.obj("item").item()
    private val mint = item.mint!!
    private val binding = BundleBinding(v.hub, v.module, item.account, item.person, mint.form)

    /** Go's byte stream of one case; reading past its end throws. */
    private class Stream(hex: String) : RandomSource {
        private val bytes = hex.chunked(2).map { it.toInt(16) }
        var used = 0
            private set

        override fun nextByte(): Int = bytes[used].also { used++ }
    }

    @Test
    fun theGeneratorMakesGosValuesFromGosStreams() {
        val g = ConfirmVectorFiles.json("generate-vector.json")
        assertEquals(1L, g.number("version"))
        assertEquals(g.obj("alphabets").texts(), PasswordGenerator.alphabets)
        val cases = g.objects("cases")
        assertEquals(16, cases.size)
        assertTrue(cases.any { it.textOrNull("error") == "rules" })
        for (c in cases) {
            val name = c.text("name")
            val rule = c.obj("rule").rule()
            val error = c.textOrNull("error")
            if (error != null) {
                assertEquals(name, "rules", error)
                assertThrows(name, PasswordRulesException::class.java) { PasswordGenerator.length(rule) }
                continue
            }
            val random = Stream(c.text("rng"))
            assertEquals(name, c.number("length").toInt(), PasswordGenerator.length(rule))
            assertEquals(name, c.text("password"), PasswordGenerator.generate(rule, random))
            assertEquals(name, c.number("used").toInt(), random.used)
        }
    }

    @Test
    fun theRequestTupleAndHashAreGosAndThePhoneTakesTheItem() {
        assertEquals(
            m.text("request_tuple"), ConfirmFormat.encode(ConfirmCrypto.requestTuple(v.hub, v.module, item)),
        )
        assertEquals(m.text("request_hash"), ConfirmFormat.encode(ConfirmCrypto.requestHash(v.hub, v.module, item)))
        assertTrue(mint.allows(item))
    }

    @Test
    fun theBundleOpensWithThePhonesKeysForItsBinding() {
        val bundle = DeviceBundle.parse(m.text("bundle"))
        assertEquals(ConfirmFormat.kid(v.public("device_agree")), bundle.kid)
        assertEquals(m.text("bundle_info"), ConfirmFormat.encode(DeviceBundle.info(binding, bundle.kid)))
        assertEquals(
            m.text("bundle_statement"),
            ConfirmFormat.encode(DeviceBundle.statement(binding, bundle.kid, bundle.ciphertext)),
        )
        val opened = bundle.open(v.agreement("device_agree"), v.public("device_bundle"), binding)
        val plain = m.obj("plain")
        assertEquals(plain.obj("values").texts(), opened.values)
        assertEquals(plain.obj("bound").texts(), opened.bound)
        // The given values and the bound texts as the item named them, a value for every generate rule.
        assertEquals(mint.bound, opened.bound)
        assertEquals(mint.values.keys + mint.generate.keys, opened.values.keys)
        for ((key, value) in mint.values) assertEquals(key, value, opened.values[key])
        for ((key, rule) in mint.generate) {
            assertEquals(key, PasswordGenerator.length(rule), opened.values.getValue(key).length)
        }
        assertEquals(m.text("bundle"), m.obj("approval").obj("result").obj("confirm").text("bundle"))
    }

    @Test
    fun theEnvelopeCarriesTheSameValuesAndItsMarkIsSigned() {
        val e = m.obj("envelope")
        val plain = e.obj("plain")
        val receiver = mint.receiver!!.id
        val kid = ConfirmFormat.kid(v.public("receiver_key"))
        fun open(value: String) =
            ConfirmEnvelope.open(value, v.agreement("receiver_key"), v.hub, v.module, receiver, item.id)

        assertEquals(e.text("info"), ConfirmFormat.encode(ConfirmEnvelope.info(v.hub, v.module, receiver, kid, item.id)))
        val envelope = open(e.text("value"))
        assertEquals(e.text("statement"), ConfirmFormat.encode(envelope.statement(v.hub, v.module, receiver, kid)))
        assertTrue(envelope.mint)
        assertEquals(m.obj("plain").obj("values").texts(), envelope.values)
        assertEquals(mint.bound, envelope.bound)
        assertEquals(mint.context, envelope.context)
        assertEquals(m.text("request_hash"), envelope.request)
        assertEquals(plain.number("approved_at"), envelope.approvedAt)
        assertEquals(plain.text("device_pub"), envelope.devicePub)
        assertEquals(plain.text("sig"), envelope.sig)
        assertEquals(e.text("value"), m.obj("approval").obj("result").obj("confirm").text("envelope"))
        // Without the mark the phone's signature does not verify.
        assertEquals(
            ConfirmError.SIGNATURE,
            assertThrows(ConfirmException::class.java) { open(m.text("unmarked_envelope")) }.error,
        )
    }

    @Test
    fun theV2DecisionsAreGosAndVerify() {
        val request = ConfirmFormat.decode(m.text("request_hash"))!!
        for (name in listOf("approval", "denial", "rules")) {
            val result = m.obj(name).obj("result")
            assertEquals(
                name, m.obj(name).text("statement"),
                ConfirmFormat.encode(decisionStatement(result, request, mint = true)),
            )
            assertTrue(name, answerVerifies(v.hub, v.module, item, result))
        }
        assertEquals("rules", m.obj("rules").obj("result").text("reason"))
        val refusals = m.objects("refusals")
        assertEquals(6, refusals.size)
        refusals.forEachIndexed { i, result ->
            assertFalse("refusal $i", answerVerifies(v.hub, v.module, item, result))
        }
        // The v1 statement of the approval does not verify: a mint's decision is v2 only.
        val approval: JsonObject = m.obj("approval").obj("result")
        assertEquals(ConfirmDecision.APPROVED.wire, approval.text("state"))
        val answer = approval.obj("confirm")
        assertEquals(
            ConfirmError.SIGNATURE,
            assertThrows(ConfirmException::class.java) {
                ConfirmFormat.verify(
                    ConfirmFormat.decodeKey(answer.text("device_pub")), decisionStatement(approval, request),
                    ConfirmFormat.decode(answer.text("sig"))!!,
                )
            }.error,
        )
    }

    /** SOURCES.md holds the copy's SHA-256 and VectorSourcesTest compares it; without the row nothing would. */
    @Test
    fun theGeneratorsCopyIsPinned() {
        assertTrue(java.io.File("SOURCES.md").readLines().any { it.startsWith("| `confirm/generate-vector.json` |") })
    }
}
