package familyhub.vectors.push

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.OpenedPush
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.push.PushKind
import familyhub.hubkit.push.PushKnownAnswerApi
import familyhub.hubkit.push.PushOpenError
import familyhub.hubkit.push.PushOpenException
import familyhub.hubkit.push.PushOpener
import familyhub.hubkit.push.PushSeal
import familyhub.vectors.GoIndentedJson
import familyhub.vectors.VectorFiles
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.util.Base64

/**
 * The vectors of `fh:docs/snippets/push-vector.json` (family-hub v1.22.0), which the hub's Go sealer writes
 * (`fh:docs/PUSH.md`, "The sealed payload"): every case opens to its plaintext, sealing it again with its nonce gives
 * its `s`, and every refusal fails.
 *
 * [writesTheVectorForTheHub] writes the same cases sealed by [PushSeal] under new nonces to
 * `vectors/build/vectors-out/`; the hub's own `TestSealVectors` checks that file in the place of its vector (the CI job
 * `reference`).
 *
 * Ported from `fh:ios/HubKit/Tests/HubKitTests/Push/PushVectorTests.swift` (family-hub v1.11.0).
 */
class PushVectorTest {
    private class Case(json: JsonObject) {
        val name = json.string("name")
        val key = bytes(json.string("key"))
        val nonce = bytes(json.string("nonce"))
        val bundle = json.string("bundle")
        val device = json.string("device")
        val aad = json.string("aad")

        /** Padded. */
        val plaintext = bytes(json.string("plaintext"))
        val s = json.string("s")

        /** The JSON in [plaintext], the padding taken off without `PushSeal`. */
        val payload = plaintext.decodeToString().trimEnd(Char(0)).encodeToByteArray()
    }

    /** A refusal names its associated data; [bundle] and [device] are read from it. */
    private class Refusal(json: JsonObject) {
        val name = json.string("name")
        val key = bytes(json.string("key"))
        val aad = json.string("aad")
        val bundle = aad.split('|')[1]
        val device = aad.split('|')[2]
        val s = json.string("s")
    }

    private val file = HubJson.parse(VectorFiles.dir.resolve(FILE).readBytes()).jsonObject
    private val cases = file.getValue("cases").jsonArray.map { Case(it.jsonObject) }
    private val refusals = file.getValue("refuse").jsonArray.map { Refusal(it.jsonObject) }

    private fun errorOf(name: String, open: () -> Unit): PushOpenError =
        assertThrows(name, PushOpenException::class.java) { open() }.error

    @Test
    fun thereAreFourCasesAndFourRefusals() {
        assertEquals(4, cases.size)
        assertEquals(4, refusals.size)
        for (c in cases) assertEquals(c.name, c.aad, "fhpush1|${c.bundle}|${c.device}")
        for (r in refusals) assertEquals(r.name, r.aad, "fhpush1|${r.bundle}|${r.device}")
    }

    @Test
    fun everyCaseOpensToItsPlaintext() {
        for (c in cases) {
            assertEquals("${c.name}: padded to the block", 0, c.plaintext.size % 256)
            assertTrue("${c.name}: at least one zero byte", c.payload.size < c.plaintext.size)
            assertArrayEquals(c.name, c.payload, PushSeal.open(c.s, c.key, c.bundle, c.device))
        }
    }

    @Test
    @OptIn(PushKnownAnswerApi::class)
    fun sealingACaseWithItsNonceGivesItsS() {
        for (c in cases) assertEquals(c.name, c.s, PushSeal.seal(c.payload, c.key, c.bundle, c.device, c.nonce))
    }

    @Test
    fun everyRefusalFailsToOpen() {
        for (r in refusals) {
            assertEquals(r.name, PushOpenError.CannotOpen, errorOf(r.name) { PushSeal.open(r.s, r.key, r.bundle, r.device) })
        }
    }

    /** The refusals through the opener: the entry of the refusal's device and key, in the refusal's app. */
    @Test
    fun theOpenerRefusesThemToo() {
        for (r in refusals) {
            val opener = PushOpener({ PushDeviceEntry(it, hub, r.key) }, r.bundle)
            assertEquals(r.name, PushOpenError.CannotOpen, errorOf(r.name) { opener.open(r.device, r.s) })
        }
    }

    private fun open(c: Case, origin: HubOrigin = hub): OpenedPush =
        PushOpener({ id -> PushDeviceEntry(c.device, origin, c.key).takeIf { id == c.device } }, c.bundle)
            .open(mapOf("r" to c.device, "s" to c.s))

    @Test
    fun theCallReadsAsItsPayload() {
        val opened = open(cases[0])
        assertEquals(PushKind.CALL, opened.payload.kind)
        assertEquals("notes", opened.payload.module)
        assertEquals("Hello notes", opened.payload.moduleName)
        assertEquals("Таблетки 💊", opened.payload.title)
        assertEquals("Пора принять таблетки.", opened.payload.spokenText)
        val call = opened.call!!
        assertEquals("ntf_k3v7q2m9x4b8c1d5", call.id)
        assertEquals(cases[0].device, call.device)
        assertEquals("u8Vq0xKXh2l3eQ9mT1yZr7Wc4Bn6Ds5Fa0Gj2Hk8Lp_", call.cap)
        assertEquals(Instant.ofEpochSecond(1_765_357_200), call.t0)
        assertEquals(Instant.ofEpochSecond(1_765_357_245), call.exp)
        assertEquals("https://hub.example.com/api/notify/public/v1", call.api)
    }

    @Test
    fun theAlertReadsAsItsPayload() {
        val opened = open(cases[1])
        assertEquals(PushKind.ALERT, opened.payload.kind)
        assertNull(opened.call)
        assertEquals("от Беллы", opened.payload.subtitle)
        assertEquals("https://maps.example.org/route?id=42&lang=ru", opened.payload.url)
        assertTrue(opened.payload.urgent)
        assertNull(opened.payload.t0)
    }

    @Test
    fun theTestCallReadsAsItsPayload() {
        val opened = open(cases[2])
        assertEquals(PushKind.TEST, opened.payload.kind)
        assertNull(opened.payload.module)
        assertNull(opened.payload.spokenText)
        assertEquals("Zx9Yw8Vu7Ts6Rq5Po4Nm3Lk2Ji1Hg0Fe_Dc-Ba9Zy8X", opened.call!!.cap)
    }

    /** `theVectorsLiveSessionOpens` of `fh:ios/HubKit/Tests/HubKitTests/Live/LiveWireTests.swift` (v1.23.0). */
    @Test
    fun theVectorsLiveSessionOpens() {
        assertEquals("alert with a live session", cases[3].name)
        val opened = open(cases[3])
        assertEquals(PushKind.ALERT, opened.payload.kind)
        assertNull(opened.call)
        assertEquals("browser", opened.payload.module)
        assertNull(opened.payload.url)
        val plain = HubJson.parse(cases[3].payload).jsonObject
        assertEquals(plain.string("live"), opened.payload.live)
        assertEquals(1_765_357_400_000, opened.payload.t0)
    }

    /** The check after opening: the same bytes, the right key, but the entry is another hub's. */
    @Test
    fun noCaseOpensForAnotherHub() {
        for (c in cases) {
            assertEquals(c.name, PushOpenError.WrongHub, errorOf(c.name) { open(c, HubOrigin.parse("https://evil.example.net")!!) })
        }
    }

    /**
     * Our own vector: the hub's cases sealed by [PushSeal.seal] under new nonces, and refusals that differ from our
     * first case as the hub's do from theirs. The JSON inside is the hub's, byte for byte, since `TestSealVectors`
     * compares it with what Go writes.
     */
    @Test
    fun writesTheVectorForTheHub() {
        val sealed = file.getValue("cases").jsonArray.zip(cases) { json, c ->
            val s = PushSeal.seal(c.payload, c.key, c.bundle, c.device)
            assertNotEquals("a new nonce", c.s, s)
            assertArrayEquals(c.payload, PushSeal.open(s, c.key, c.bundle, c.device))
            json.jsonObject.with("nonce" to base64(bytes(s).copyOf(12)), "s" to s)
        }
        val first = sealed[0].string("s")
        val refused = file.getValue("refuse").jsonArray.map { json ->
            // The last refusal is a flipped bit of the tag, the others the first case's `s` under other inputs.
            val flipped = json.jsonObject.string("s") != cases[0].s
            val s = if (flipped) base64(bytes(first).also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() }) else first
            json.jsonObject.with("s" to s)
        }
        assertEquals("one flipped bit", 1, refused.count { it.string("s") != first })

        val out = VectorFiles.out.resolve("push-vector.json")
        out.parentFile.mkdirs()
        val vector = JsonObject(file + mapOf("cases" to JsonArray(sealed), "refuse" to JsonArray(refused)))
        out.writeText(GoIndentedJson.encode(vector) + "\n")
        assertEquals(vector, HubJson.parse(out.readBytes()))
    }

    private companion object {
        const val FILE = "push/push-vector.json"
        val hub = HubOrigin.parse("https://hub.example.com")!!

        fun bytes(base64: String): ByteArray = Base64.getDecoder().decode(base64)

        fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        fun JsonObject.string(name: String): String =
            getValue(name).jsonPrimitive.also { check(it.isString) { "$name is not a string" } }.content

        fun JsonObject.with(vararg fields: Pair<String, String>): JsonObject =
            JsonObject(this + fields.associate { (name, value) -> name to JsonPrimitive(value) as JsonElement })
    }
}
