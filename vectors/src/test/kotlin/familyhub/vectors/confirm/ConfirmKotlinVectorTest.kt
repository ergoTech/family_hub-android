package familyhub.vectors.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmEnvelope
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.confirm.ConfirmReceiver
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.PasswordGenerator
import familyhub.hubkit.confirm.SystemRandomSource
import familyhub.vectors.GoIndentedJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.Instant

// The Kotlin vector of confirmations: what HubKit computes and signs with the throwaway keys of confirm-vector.json,
// in the format of fh:pkg/contract/confirm/testdata/swift-vector.json, for Go's TestSwiftVector to check in its place.
//
// The items (`login`, `mint_item`) are Go's, from the same file, but for the login's bundle: that one Kotlin sealed and
// signed itself, as it did the forged one, the mint's new bundle with the values it made, both envelopes, the proof of
// the device keys, and the three decisions.
//
// To make it again, from the repository's root:
//
//     ./gradlew :vectors:test --tests 'familyhub.vectors.confirm.ConfirmKotlinVectorTest.writeTheKotlinVector' \
//         -PkotlinVectorOut=vectors/confirm/kotlin-vector.json
//
// Ported from ios/HubKit/Tests/HubKitTests/Confirm/ConfirmSwiftVectorTests.swift (family-hub v1.23.0).
class ConfirmKotlinVectorTest {
    private val v = ConfirmVector()
    private val device = "dAlice-iPhone-000001"

    private fun b64(data: ByteArray) = ConfirmFormat.encode(data)

    /** Seals [values] and [bound] to the vector's phone and signs with its key [signer], as HubKit does for a mint. */
    private fun seal(
        values: Map<String, String>,
        bound: Map<String, String>,
        binding: BundleBinding,
        signer: String = "device_bundle",
    ) = DeviceBundle.seal(values, bound, v.public("device_agree"), binding) { v.sign(signer, it) }

    private fun mintBinding(item: ConfirmItem) =
        BundleBinding(v.hub, v.module, item.account, item.person, item.mint!!.form)

    private fun make(): JsonObject {
        val sign = v.public("device_sign")
        val agree = v.public("device_agree")
        val plain = v.bundle.obj("plain")
        val (values, bound) = plain.obj("values").texts() to plain.obj("bound").texts()
        val sealed = seal(values, bound, v.binding)
        val goLogin = v.login.obj("item")
        val login = JsonObject(goLogin + ("bundle" to JsonObject(goLogin.obj("bundle") + ("value" to JsonPrimitive(sealed)))))
        // The envelope names the moment of the approval, so the decision must too.
        val at = v.json.obj("envelope").obj("plain").number("approved_at")
        fun envelope(
            item: ConfirmItem,
            receiver: ConfirmReceiver,
            context: String,
            values: Map<String, String>,
            bound: Map<String, String>,
        ) = ConfirmEnvelope(
            confirm = item.id,
            request = b64(ConfirmCrypto.requestHash(v.hub, v.module, item)),
            context = context,
            values = values,
            bound = bound,
            approvedAt = at,
            mint = item.mint != null,
        ).seal(ConfirmFormat.decodeKey(receiver.key), v.hub, v.module, receiver.id, sign) {
            v.sign("device_sign", it)
        }

        val opened = DeviceBundle.parse(sealed).open(v.agreement("device_agree"), v.public("device_bundle"), v.binding)
        val envelope = login.item().let { item ->
            envelope(item, item.bundle!!.receiver!!, item.bundle!!.context, opened.values, opened.bound)
        }

        val mintItem = v.json.obj("mint").obj("item")
        val minting = mintItem.item()
        val mint = minting.mint!!
        val made = mint.values + mint.generate.mapValues { (_, rule) ->
            PasswordGenerator.generate(rule, SystemRandomSource())
        }
        val mintBundle = seal(made, mint.bound, mintBinding(minting))
        val mintEnvelope = envelope(minting, mint.receiver!!, mint.context, made, mint.bound)

        val mismatchExpect = buildJsonObject { put("site", "https://login.example.com.evil.example") }
        val mismatchBundle = JsonObject(login.obj("bundle") + ("expect" to mismatchExpect))
        val mismatchItem = JsonObject(login + ("bundle" to mismatchBundle))

        fun result(
            item: JsonObject,
            decision: ConfirmDecision,
            reason: String,
            envelope: String?,
            bundle: String? = null,
        ) = buildJsonObject {
            val request = ConfirmCrypto.requestHash(v.hub, v.module, item.item())
            val kid = ConfirmFormat.kid(sign)
            val statement = ConfirmCrypto.decisionStatement(
                request, decision, reason, kid, at, envelope, mint = item.item().mint != null, bundle = bundle,
            )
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
                if (bundle != null) put("bundle", bundle)
            }
        }

        return buildJsonObject {
            put(
                "comment",
                "Made by the Android app's HubKit (vectors/src/test/kotlin/familyhub/vectors/confirm/" +
                    "ConfirmKotlinVectorTest.kt) with the throwaway keys of family-hub's " +
                    "docs/snippets/confirm-vector.json: not secrets. The items are that file's; the bundles, " +
                    "the values of the mint, the envelopes, the proof and the decisions are HubKit's own.",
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
            put("plain", plain)
            put("bundle_key", b64(v.public("device_bundle")))
            put("bundle", sealed)
            put("forged", seal(values, bound, v.binding, signer = "device_sign"))
            put("login", login)
            put("approval", result(login, ConfirmDecision.APPROVED, "", envelope))
            put("mismatch_item", mismatchItem)
            put("mismatch", result(mismatchItem, ConfirmDecision.FAILED, "mismatch", null))
            put("mint_item", mintItem)
            put("mint_approval", result(mintItem, ConfirmDecision.APPROVED, "", mintEnvelope, mintBundle))
        }
    }

    private fun text(vector: JsonObject) = GoIndentedJson.encode(vector) + "\n"

    /** What Go's TestSwiftVector checks. */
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
        val opened = DeviceBundle.parse(k.text("bundle")).open(v.agreement("device_agree"), bundleKey, v.binding)
        assertEquals(k.obj("plain").obj("values").texts(), opened.values)
        assertEquals(k.obj("plain").obj("bound").texts(), opened.bound)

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

        val envelope = openEnvelope(k)
        assertFalse("an envelope opened from a stored bundle is never marked", envelope.mint)
        assertEquals(k.obj("keys").text("sign"), envelope.devicePub)
        assertEquals(opened.values, envelope.values)
        assertEquals(opened.bound, envelope.bound)
        assertEquals(login.bundle!!.context, envelope.context)
        assertEquals(b64(ConfirmCrypto.requestHash(hub, module, login)), envelope.request)
        assertEquals(answer.number("decided_at"), envelope.approvedAt)
        checkMint(k)
    }

    /** Go's `checkSwiftMint`. */
    private fun checkMint(k: JsonObject) {
        val item = k.obj("mint_item").item()
        val mint = item.mint!!
        val approval = k.obj("mint_approval")
        val answer = approval.obj("confirm")
        fun verifies(result: JsonObject) = answerVerifies(k.text("hub"), k.text("module"), item, result)
        assertTrue(mint.allows(item))
        assertEquals(ConfirmDecision.APPROVED.wire, approval.text("state"))
        assertTrue(verifies(approval))

        val opened = openMintBundle(k)
        assertEquals(mint.bound, opened.bound)
        assertEquals(mint.values.keys + mint.generate.keys, opened.values.keys)
        for ((key, value) in mint.values) assertEquals(key, value, opened.values[key])
        for ((key, rule) in mint.generate) {
            assertEquals(key, PasswordGenerator.length(rule), opened.values.getValue(key).length)
        }

        val envelope = openMintEnvelope(k)
        assertTrue("the phone marks a mint's envelope", envelope.mint)
        assertEquals(opened.values, envelope.values)
        assertEquals(opened.bound, envelope.bound)
        assertEquals(mint.context, envelope.context)
        assertEquals(b64(ConfirmCrypto.requestHash(k.text("hub"), k.text("module"), item)), envelope.request)

        // The decision covers the bundle: another bundle (the login's) breaks it, and so does none.
        val swapped = JsonObject(answer + ("bundle" to k.getValue("bundle")))
        assertFalse(verifies(JsonObject(approval + ("confirm" to swapped))))
        assertFalse(verifies(JsonObject(approval + ("confirm" to JsonObject(answer - "bundle")))))
    }

    /** The approval's envelope, opened as the receiver does. */
    private fun openEnvelope(k: JsonObject): ConfirmEnvelope =
        openEnvelope(k, "approval", k.obj("login").item().let { it.id to it.bundle!!.receiver!! })

    private fun openMintEnvelope(k: JsonObject): ConfirmEnvelope =
        openEnvelope(k, "mint_approval", k.obj("mint_item").item().let { it.id to it.mint!!.receiver!! })

    private fun openEnvelope(k: JsonObject, result: String, of: Pair<String, ConfirmReceiver>) = ConfirmEnvelope.open(
        k.obj(result).obj("confirm").text("envelope"), v.agreement("receiver_key"), k.text("hub"), k.text("module"),
        of.second.id, of.first,
    )

    private fun openMintBundle(k: JsonObject) =
        DeviceBundle.parse(k.obj("mint_approval").obj("confirm").text("bundle")).open(
            v.agreement("device_agree"), ConfirmFormat.decodeKey(k.text("bundle_key")),
            mintBinding(k.obj("mint_item").item()),
        )

    @Test
    fun aFreshVectorChecks() = check(make())

    @Test
    fun theCommittedVectorChecks() {
        val committed = ConfirmVectorFiles.json("kotlin-vector.json")
        check(committed)
        assertEquals(text(committed), ConfirmVectorFiles.file("kotlin-vector.json").readText())
        // What differs from a fresh one is random: ECDSA, HPKE and the values the mint made; and the login's request
        // hash, which covers its bundle. What the login's bundle and envelope hold, but for that, is the same (check()
        // compares it with the file's own `plain`).
        val fresh = make()
        assertEquals(withoutRandom(fresh), withoutRandom(committed))
        assertEquals(v.bundle.obj("plain"), committed.obj("plain"))
        assertNotEquals("each mint makes its own values", openMintBundle(fresh).values, openMintBundle(committed).values)
    }

    private fun withoutRandom(k: JsonObject): JsonObject {
        fun unsigned(name: String, vararg more: String) = name to
            JsonObject(k.obj(name) + ("confirm" to JsonObject(k.obj(name).obj("confirm") - "sig" - more.toSet())))
        fun unsealed(name: String) =
            name to JsonObject(k.obj(name) + ("bundle" to JsonObject(k.obj(name).obj("bundle") - "value")))
        return JsonObject(
            k - "bundle" - "forged" + mapOf(
                "keys" to JsonObject(k.obj("keys") - "proof"),
                unsealed("login"),
                unsealed("mismatch_item"),
                unsigned("approval", "request", "envelope"),
                unsigned("mismatch", "request"),
                unsigned("mint_approval", "envelope", "bundle"),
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
