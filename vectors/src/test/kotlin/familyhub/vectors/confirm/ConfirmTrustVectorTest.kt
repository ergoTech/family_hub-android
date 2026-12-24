package familyhub.vectors.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.confirm.ConfirmCrypto
import familyhub.hubkit.confirm.ConfirmError
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.sealed.hex
import familyhub.vectors.VectorFiles
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Confirmations that pair a receiver (docs/CONTRACT.md "Pairing a receiver"): Go's vector (`trust-vector.json`) and the
 * iPhone app's (`swift_trust_vector.json`), both of family-hub v1.17.1.
 *
 * [writesTheVectorForGo] writes a pairing hashed by this app to `vectors/build/vectors-out/`; Go's
 * `TestSwiftTrustVector` checks that file in the place of the iPhone app's (the CI job `reference`).
 *
 * Ported from pkg/contract/confirm/trust_test.go and
 * ios/HubKit/Tests/HubKitTests/Confirm/ConfirmTrustTests.swift (family-hub v1.16.0): the format only.
 */
class ConfirmTrustVectorTest {
    private val go = ConfirmVectorFiles.json("trust-vector.json")
    private val swift = ConfirmVectorFiles.json("swift_trust_vector.json")

    private fun JsonObject.hash(item: ConfirmItem = obj("item").item()) =
        ConfirmCrypto.requestHash(text("hub"), text("module"), item).hex()

    /** As in ConfirmVectorTest: VectorSourcesTest compares only the copies that have a row. */
    @Test
    fun theCopiesArePinned() {
        val rows = File("SOURCES.md").readLines()
        for (name in listOf("trust-vector.json", "swift_trust_vector.json")) {
            assertTrue(name, rows.any { it.startsWith("| `confirm/$name` |") })
        }
    }

    @Test
    fun theRequestTupleAndHashesAreGosAndSwifts() {
        val item = go.obj("item").item()
        assertEquals(
            go.text("request_tuple"), ConfirmCrypto.requestTuple(go.text("hub"), go.text("module"), item).hex(),
        )
        assertEquals(go.text("request_hash"), go.hash())
        assertEquals(swift.text("request_hash"), swift.hash())
        for (vector in listOf(go, swift)) ConfirmCrypto.checkTrust(vector.obj("item").item())
    }

    @Test
    fun theTrustGoesAfterTheBundlesZeroAndEveryPartOfItIsHashed() {
        val item = go.obj("item").item()
        val trust = item.trust!!
        val plain = item.copy(trust = null)
        fun tuple(item: ConfirmItem) = ConfirmCrypto.requestTuple(go.text("hub"), go.text("module"), item)
        assertArrayEquals(
            tuple(plain) + ConfirmFormat.tuple(listOf("trust", trust.id, trust.name, trust.identity)), tuple(item),
        )
        val otherKey = ConfirmVector().keys.obj("receiver_key").text("public")
        for (other in listOf(
            null, trust.copy(id = "rcv_mac_2"), trust.copy(name = "macbook-air"), trust.copy(identity = otherKey),
        )) {
            assertNotEquals("$other", go.hash(), go.hash(item.copy(trust = other)))
        }
    }

    @Test
    fun theFingerprintIsGos() {
        val key = ConfirmFormat.decodeKey(go.obj("item").obj("trust").text("identity"))
        assertEquals(go.text("fingerprint"), ConfirmFormat.fingerprint(key))
        assertEquals(go.text("code"), ConfirmFormat.fingerprint(key).replace(" ", ""))
    }

    @Test
    fun theApprovalVerifiesForTheTrustAndWithoutAnEnvelopeOnly() {
        val (hub, module) = go.text("hub") to go.text("module")
        val item = go.obj("item").item()
        val approval = go.obj("approval")
        assertTrue(answerVerifies(hub, module, item, approval))
        assertFalse("without its trust", answerVerifies(hub, module, item.copy(trust = null), approval))
        val envelope = ConfirmVector().json.obj("envelope").text("value")
        val answer = JsonObject(approval.obj("confirm") + ("envelope" to JsonPrimitive(envelope)))
        assertFalse("an envelope", answerVerifies(hub, module, item, JsonObject(approval + ("confirm" to answer))))
    }

    @Test
    fun trustWithABundleOrForAnySessionIsRefused() {
        val item = go.obj("item").item()
        val bundle = ConfirmVector().login.obj("item").item().bundle!!
        for (bad in listOf(item.copy(bundle = bundle), item.copy(requires = "any"))) {
            val refusals = listOf(
                assertThrows(ConfirmException::class.java) { ConfirmCrypto.checkTrust(bad) },
                assertThrows(ConfirmException::class.java) { go.hash(bad) },
            )
            for (refusal in refusals) assertEquals(ConfirmError.FORMAT, refusal.error)
        }
    }

    /**
     * Our own vector, in the format of `swift_trust_vector.json`. Its texts hold what the other two do not: a character
     * outside the BMP, a zero-width joiner, a combining mark and characters JSON escapes.
     */
    @Test
    fun writesTheVectorForGo() {
        fun point(code: Int) = String(Character.toChars(code))
        val laptop = point(0x1F469) + point(0x200D) + point(0x1F4BB)
        val decomposed = "Zoe" + point(0x308)
        val source = go.obj("item")
        val trust = JsonObject(source.obj("trust") + ("name" to JsonPrimitive("$decomposed <\"Mac\"> $laptop")))
        val item = JsonObject(
            source + mapOf(
                "title" to JsonPrimitive("Pair $decomposed & $laptop?"),
                "lines" to JsonArray(listOf(JsonPrimitive("For: \\Paseo\\ $laptop"))),
                "trust" to trust,
            ),
        )
        ConfirmCrypto.checkTrust(item.item())
        val vector = buildJsonObject {
            put("hub", go.text("hub"))
            put("module", go.text("module"))
            put("item", item)
            put("request_hash", go.hash(item.item()))
        }

        val out = VectorFiles.out.resolve("confirm-trust-vector.json")
        out.parentFile.mkdirs()
        out.writeText("$vector\n")
        assertEquals(vector, HubJson.parse(out.readBytes()))
    }
}
