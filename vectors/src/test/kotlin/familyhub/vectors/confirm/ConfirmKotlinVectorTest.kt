package familyhub.vectors.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.vectors.GoIndentedJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant

// The Kotlin vector of confirmations: what HubKit computes and signs with the throwaway keys of confirm-vector.json,
// in the format of fh:pkg/contract/confirm/testdata/swift-vector.json, for Go's TestSwiftVector to check in its place.
//
// HubKit has no HPKE yet (T8.2), so the two sealed parts are Go's own, copied from confirm-vector.json: the bundle
// (with its signature) and the envelope. Kotlin's own are the proof of the device keys, the signature of the forged
// bundle, both request hashes, both decisions and their signatures. The file's comment says the same.
//
// To make it again, from the repository's root:
//
//     ./gradlew :vectors:test --tests 'familyhub.vectors.confirm.ConfirmKotlinVectorTest.writeTheKotlinVector' \
//         -PkotlinVectorOut=vectors/confirm/kotlin-vector.json
//
// Ported from ios/HubKit/Tests/HubKitTests/Confirm/ConfirmSwiftVectorTests.swift (family-hub v1.11.0).
class ConfirmKotlinVectorTest {
    private val v = ConfirmVector()
    private val device = "dAlice-iPhone-000001"

    private fun b64(data: ByteArray) = ConfirmFormat.encode(data)

    private fun make(): JsonObject {
        val sign = v.public("device_sign")
        val agree = v.public("device_agree")
        val bundle = DeviceBundle.parse(v.bundle.text("value"))
        val forgedSignature = v.sign("device_sign", DeviceBundle.statement(v.binding, bundle.kid, bundle.ciphertext))
        val login = v.login.obj("item")
        val envelope = v.json.obj("envelope")
        // The envelope names the moment of the approval, so the decision must too.
        val at = envelope.obj("plain").number("approved_at")

        val mismatchExpect = buildJsonObject { put("site", "https://login.example.com.evil.example") }
        val mismatchBundle = JsonObject(login.obj("bundle") + ("expect" to mismatchExpect))
        val mismatchItem = JsonObject(login + ("bundle" to mismatchBundle))

        fun result(item: JsonObject, decision: ConfirmDecision, reason: String, envelope: String?) = buildJsonObject {
            val request = ConfirmCrypto.requestHash(v.hub, v.module, item.item())
            val kid = ConfirmFormat.kid(sign)
            val statement = ConfirmCrypto.decisionStatement(request, decision, reason, kid, at, envelope)
            put("id", item.text("id"))
            put("state", decision.wire)
            if (reason.isNotEmpty()) put("reason", reason)
            put("device", "Android")
            put("at", HubJson.formatTime(Instant.ofEpochMilli(at)))
            putJsonObject("confirm") {
                put("via", "device")
                put("decided_at", at)
                put("device_key", kid)
                put("device_pub", b64(sign))
                put("request", b64(request))
                put("sig", b64(v.sign("device_sign", statement)))
                if (envelope != null) put("envelope", envelope)
            }
        }

        return buildJsonObject {
            put(
                "comment",
                "Made by the Android app's HubKit (vectors/src/test/kotlin/familyhub/vectors/confirm/" +
                    "ConfirmKotlinVectorTest.kt) with the throwaway keys of family-hub's " +
                    "docs/snippets/confirm-vector.json: not secrets. The bundle and the envelope are copied " +
                    "from that file, as HubKit has no HPKE yet; the proof, the forged bundle's signature, " +
                    "the request hashes and the decisions are HubKit's own.",
            )
            put("hub", v.hub)
            put("module", v.module)
            put("device", device)
            put("acc", v.binding.account)
            put("person", v.binding.person)
            put("form", v.binding.form)
            putJsonObject("keys") {
                put("sign", b64(sign))
                put("agree", b64(agree))
                put("proof", b64(v.sign("device_sign", ConfirmCrypto.keysStatement(v.hub, device, sign, agree))))
            }
            put("plain", v.bundle.obj("plain"))
            put("bundle_key", b64(v.public("device_bundle")))
            put("bundle", v.bundle.text("value"))
            put("forged", DeviceBundle.PREFIX + bundle.kid + "." + b64(bundle.ciphertext) + "." + b64(forgedSignature))
            put("login", login)
            put("approval", result(login, ConfirmDecision.APPROVED, "", envelope.text("value")))
            put("mismatch_item", mismatchItem)
            put("mismatch", result(mismatchItem, ConfirmDecision.FAILED, "mismatch", null))
        }
    }

    private fun text(vector: JsonObject) = GoIndentedJson.encode(vector) + "\n"

    /** What Go's TestSwiftVector checks, but for opening the bundle and the envelope. */
    private fun check(k: JsonObject) {
        val (hub, module) = k.text("hub") to k.text("module")
        val sign = ConfirmFormat.decodeKey(k.obj("keys").text("sign"))
        val agree = ConfirmFormat.decodeKey(k.obj("keys").text("agree"))
        val proof = ConfirmFormat.decode(k.obj("keys").text("proof"))!!
        assertArrayEquals(v.public("device_sign"), sign)
        assertArrayEquals(v.public("device_agree"), agree)
        ConfirmFormat.verify(sign, ConfirmCrypto.keysStatement(hub, k.text("device"), sign, agree), proof)

        val bundleKey = ConfirmFormat.decodeKey(k.text("bundle_key"))
        DeviceBundle.parse(k.text("bundle")).verify(bundleKey, v.binding)
        val forged = DeviceBundle.parse(k.text("forged"))
        assertEquals(
            ConfirmError.SIGNATURE,
            assertThrows(ConfirmException::class.java) { forged.verify(bundleKey, v.binding) }.error,
        )
        forged.verify(sign, v.binding)

        val login = k.obj("login").item()
        val mismatchItem = k.obj("mismatch_item").item()
        val approval = k.obj("approval")
        assertEquals(k.text("bundle"), login.bundle!!.value)
        assertTrue(answerVerifies(hub, module, login, approval))
        assertTrue(answerVerifies(hub, module, mismatchItem, k.obj("mismatch")))
        assertEquals("mismatch", k.obj("mismatch").text("reason"))
        assertFalse("an answer is bound to its request", answerVerifies(hub, module, mismatchItem, approval))
        val answer = approval.obj("confirm")
        val later = JsonObject(answer + ("decided_at" to JsonPrimitive(answer.number("decided_at") + 1)))
        assertFalse(answerVerifies(hub, module, login, JsonObject(approval + ("confirm" to later))))
    }

    @Test
    fun aFreshVectorChecks() = check(make())

    @Test
    fun theCommittedVectorChecks() {
        val committed = ConfirmVectorFiles.json("kotlin-vector.json")
        check(committed)
        assertEquals(text(committed), ConfirmVectorFiles.file("kotlin-vector.json").readText())
        // Only the signatures differ from a fresh one: ECDSA is randomized.
        assertEquals(withoutSignatures(make()), withoutSignatures(committed))
    }

    private fun withoutSignatures(k: JsonObject): JsonObject {
        fun unsigned(result: JsonObject) = JsonObject(result + ("confirm" to JsonObject(result.obj("confirm") - "sig")))
        return JsonObject(
            k + mapOf(
                "keys" to JsonObject(k.obj("keys") - "proof"),
                "forged" to JsonPrimitive(k.text("forged").substringBeforeLast('.')),
                "approval" to unsigned(k.obj("approval")),
                "mismatch" to unsigned(k.obj("mismatch")),
            ),
        )
    }

    /** Runs only with -PkotlinVectorOut=<file>: writes a fresh Kotlin vector there. */
    @Test
    fun writeTheKotlinVector() {
        val out = System.getProperty("fh.kotlinVectorOut")
        assumeTrue("-PkotlinVectorOut is not set", !out.isNullOrEmpty())
        val vector = make()
        check(vector)
        val file = File(out!!)
        file.parentFile?.mkdirs()
        file.writeText(text(vector))
    }
}
