package familyhub.hubkit.push

import familyhub.hubkit.client.HubOrigin
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * Opening and checking a payload. The cases of `fh:ios/HubKit/Tests/HubKitTests/Push/PushOpenerTests.swift` and, for a
 * confirmation, of `Confirm/ConfirmWireTests.swift` (family-hub v1.11.0), and those of `fh:docs/PUSH.md`, "The sealed
 * payload", that the Swift code reads otherwise.
 */
class PushOpenerTest {
    private val hub = HubOrigin.parse("https://hub.example.com")!!
    private val cap = "c".repeat(43)
    private val api = "https://hub.example.com/api/notify/public/v1"
    private val entry = PushDeviceEntry("dAlice-iPhone-000001", hub, ByteArray(32) { 7 })

    private fun opener(vararg entries: PushDeviceEntry = arrayOf(entry)) =
        PushOpener({ id -> entries.firstOrNull { it.deviceId == id } }, BUNDLE)

    private fun seal(json: String, entry: PushDeviceEntry = this.entry) =
        PushSeal.seal(json.encodeToByteArray(), entry.sealKey, BUNDLE, entry.deviceId)

    private fun open(json: String): OpenedPush = opener().open(entry.deviceId, seal(json))

    private fun errorOf(open: () -> Unit): PushOpenError = assertThrows(PushOpenException::class.java) { open() }.error

    private fun refusal(json: String): PushOpenError = errorOf { open(json) }

    private val callFields: Map<String, JsonElement> = linkedMapOf(
        "v" to JsonPrimitive(1), "hub" to JsonPrimitive("https://hub.example.com"), "kind" to JsonPrimitive("call"),
        "id" to JsonPrimitive("ntf_1"), "module" to JsonPrimitive("notes"), "title" to JsonPrimitive("Ring"),
        "t0" to JsonPrimitive(1_765_357_200_000), "exp" to JsonPrimitive(1_765_357_245_000), "cap" to JsonPrimitive(cap),
        "api" to JsonPrimitive(api),
    )

    /** A call's JSON with some fields changed; a null leaves the field out. */
    private fun call(vararg changes: Pair<String, Any?>): String {
        val fields = LinkedHashMap(callFields)
        for ((key, value) in changes) {
            when (value) {
                null -> fields.remove(key)
                is JsonElement -> fields[key] = value
                is String -> fields[key] = JsonPrimitive(value)
                is Number -> fields[key] = JsonPrimitive(value)
                is Boolean -> fields[key] = JsonPrimitive(value)
                else -> error("no JSON for $value")
            }
        }
        return JsonObject(fields).toString()
    }

    private fun alert(vararg changes: Pair<String, Any?>): String =
        call("kind" to "alert", "exp" to null, "cap" to null, "api" to null, *changes)

    private fun confirm(vararg changes: Pair<String, Any?>): String =
        call("kind" to "confirm", "module" to "vault", "module_name" to "Vault", "code" to "4821", *changes)

    @Test
    fun aPayloadTheAppSealsOpensAsItWas() {
        val alert = PushPayload(
            hub = "https://hub.example.com", kind = PushKind.ALERT, id = "ntf_2", module = "notes", moduleName = "Notes",
            title = "Hi", subtitle = "From", body = "Text <&> \"quoted\"", url = "https://example.com/x?a=1&b=2",
            urgent = true, t0 = 1_765_357_200_000,
        )
        val call = PushPayload(
            hub = "https://hub.example.com", kind = PushKind.CALL, id = "ntf_3", speech = "Say", code = "AB12",
            t0 = 1, exp = 2, cap = cap, api = api,
        )
        for (payload in listOf(alert, call)) {
            val s = PushSeal.seal(payload, entry.sealKey, BUNDLE, entry.deviceId)
            val opened = opener().open(mapOf("r" to entry.deviceId, "s" to s))
            assertEquals(payload, opened.payload)
            assertEquals(hub, opened.origin)
        }
    }

    @Test
    fun thePayloadIsWrittenAsTheHubWritesIt() {
        val payload = PushPayload(
            hub = "https://hub.example.com", kind = PushKind.CONFIRM, id = "ntf_4", module = "vault", title = "",
            code = "4821", t0 = 1, exp = 2, cap = cap, api = api,
        )
        assertEquals(
            """{"v":1,"hub":"https://hub.example.com","kind":"confirm","id":"ntf_4","module":"vault","code":"4821",""" +
                """"t0":1,"exp":2,"cap":"$cap","api":"$api"}""",
            PushPayloadJson.write(payload).decodeToString(),
        )
    }

    /** `aPushKeepsOnlyAWellFormedLiveSession` of `fh:ios/HubKit/Tests/HubKitTests/Live/LiveWireTests.swift` (v1.23.0). */
    @Test
    fun aPushKeepsOnlyAWellFormedLiveSession() {
        fun live(value: String) = open(alert("live" to value)).payload
        assertEquals("l-0123456789abcdef", live("l-0123456789abcdef").live)
        assertNull(live("l-../../admin").live)
        assertNull(live("").live)
        val written = PushPayloadJson.write(live("l-0123456789abcdef")).decodeToString()
        assertEquals("l-0123456789abcdef", open(written).payload.live)
    }

    /** The two keys only an Android phone's push has (`fh:docs/PUSH.md`, "Android"), written after the hub's others. */
    @Test
    fun quietAndCollapseAreReadAndLeftOutWhenTheyDoNotApply() {
        val plain = open(alert()).payload
        assertFalse(plain.quiet)
        assertNull(plain.collapse)
        val group = "0123456789abcdef0123456789abcdef"
        val read = open(alert("quiet" to true, "collapse" to group)).payload
        assertTrue(read.quiet)
        assertEquals(group, read.collapse)
        val written = PushPayloadJson.write(read).decodeToString()
        assertTrue(written, written.endsWith(""","quiet":true,"collapse":"$group"}"""))
        assertFalse(PushPayloadJson.write(plain).decodeToString().contains("quiet"))
    }

    @Test
    fun aCallOpensWithItsCall() {
        val opened = open(call())
        val call = opened.call!!
        assertNull(opened.confirm)
        assertEquals(hub, call.origin)
        assertEquals("ntf_1", call.id)
        assertEquals(entry.deviceId, call.device)
        assertEquals(cap, call.cap)
        assertEquals(api, call.api)
        assertEquals(Instant.ofEpochSecond(1_765_357_200), call.t0)
        assertEquals(Instant.ofEpochSecond(1_765_357_245), call.exp)
        assertEquals(Instant.ofEpochSecond(1_765_357_260), call.answerDeadline)
        assertTrue(call.isRinging(Instant.ofEpochMilli(1_765_357_244_999)))
        assertFalse("exp has passed", call.isRinging(Instant.ofEpochMilli(1_765_357_245_000)))
    }

    @Test
    fun whatACallSays() {
        assertEquals("Ring", open(call("body" to "Text")).payload.spokenText)
        assertEquals("Say", open(call("speech" to "Say")).payload.spokenText)
        assertEquals("Text", open(call("title" to null, "body" to "Text")).payload.spokenText)
        assertNull(open(call("kind" to "test", "title" to null)).payload.spokenText)
    }

    @Test
    fun emptyNullAndUnknownFieldsAreIgnored() {
        val payload = open(
            call("subtitle" to "", "body" to JsonNull, "future" to JsonObject(mapOf("x" to JsonPrimitive(1)))),
        ).payload
        assertNull(payload.subtitle)
        assertNull(payload.body)
        assertFalse(payload.urgent)
    }

    @Test
    fun aMalformedPushIsRefused() {
        val s = seal(call())
        val o = opener()
        assertEquals(PushOpenError.Malformed, errorOf { o.open("short", s) })
        assertEquals(PushOpenError.Malformed, errorOf { o.open("has a space in it, so no", s) })
        assertEquals(PushOpenError.Malformed, errorOf { o.open("d".repeat(65), s) })
        assertEquals(PushOpenError.Malformed, errorOf { o.open(entry.deviceId, "not base64!") })
        assertEquals(PushOpenError.Malformed, errorOf { o.open(mapOf("r" to entry.deviceId)) })
        assertEquals(PushOpenError.Malformed, errorOf { o.open(mapOf("s" to s)) })
    }

    @Test
    fun anUnknownDeviceAndAStoreFailureAreTheirOwn() {
        val s = seal(call())
        assertEquals(PushOpenError.UnknownDevice, errorOf { opener(*emptyArray()).open(entry.deviceId, s) })
        val broken = PushOpener({ throw PushKeyStoreException("locked") }, BUNDLE)
        assertEquals(PushOpenError.KeyStore, errorOf { broken.open(entry.deviceId, s) })
        val undocumented = PushOpener({ throw IllegalStateException("a bug") }, BUNDLE)
        assertEquals(PushOpenError.KeyStore, errorOf { undocumented.open(entry.deviceId, s) })
    }

    @Test
    fun aPayloadOfAnotherEntryDoesNotOpen() {
        // Filed under this entry's id: the key and the id both differ from what it was sealed for.
        val other = PushDeviceEntry("dBella-iPhone-000002", hub, ByteArray(32) { 8 })
        assertEquals(
            PushOpenError.CannotOpen,
            errorOf { opener(entry, other).open(entry.deviceId, seal(call(), other)) },
        )
        // With this entry's key too, the id is still bound; and so is the app.
        val sameKey = PushDeviceEntry(other.deviceId, hub, entry.sealKey)
        assertEquals(
            PushOpenError.CannotOpen,
            errorOf { opener(entry, sameKey).open(entry.deviceId, seal(call(), sameKey)) },
        )
        assertEquals(
            PushOpenError.CannotOpen,
            errorOf { PushOpener({ entry }, "another.app").open(entry.deviceId, seal(call())) },
        )
    }

    @Test
    fun notJsonAndAnUnknownKindAreRefused() {
        val refused = mapOf(
            "text" to "not json",
            "empty" to "",
            "a list" to "[]",
            "an unknown kind" to call("kind" to "page"),
            "a kind in capitals" to call("kind" to "CALL"),
            "no id" to call("id" to null),
            // The hub leaves empty fields out: an empty id is a missing one.
            "an empty id" to call("id" to ""),
            "no v" to call("v" to null),
            "v as text" to call("v" to "1"),
            "v with a fraction" to call("v" to 1.5),
            "no hub" to call("hub" to null),
            "t0 as text" to call("t0" to "1765357200000"),
            "urgent as text" to call("urgent" to "true"),
            "a title that is not text" to call("title" to 1),
        )
        for ((name, json) in refused) assertEquals(name, PushOpenError.NotJson, refusal(json))
        // Zero bytes end the JSON: one inside it stays and is refused.
        assertEquals(PushOpenError.NotJson, refusal(call() + "\u0000" + "x"))
    }

    @Test
    fun anotherVersionIsRefused() {
        assertEquals(PushOpenError.UnsupportedVersion(2), refusal(call("v" to 2)))
        assertEquals(PushOpenError.UnsupportedVersion(0), refusal(call("v" to 0)))
        assertEquals("the version is read first", PushOpenError.UnsupportedVersion(2), refusal("""{"v":2,"whatever":true}"""))
    }

    @Test
    fun aPayloadOfAnotherHubIsRefused() {
        for (other in listOf("https://evil.example.net", "http://hub.example.com", "https://hub.example.com:8443", "")) {
            assertEquals(other, PushOpenError.WrongHub, refusal(call("hub" to other)))
        }
        // The same origin spelled differently is the same hub.
        assertNotNull(open(call("hub" to "https://Hub.Example.com/")).call)
    }

    @Test
    fun aCallMustCarryEveryCallField() {
        for (kind in listOf("call", "test")) {
            for (field in listOf("api", "cap", "t0", "exp")) {
                assertEquals("$kind without $field", PushOpenError.BadCall, refusal(call("kind" to kind, field to null)))
            }
        }
        assertEquals("a short cap", PushOpenError.BadCall, refusal(call("cap" to "abc")))
        assertEquals("a long cap", PushOpenError.BadCall, refusal(call("cap" to cap + "c")))
        assertEquals("a cap outside base64url", PushOpenError.BadCall, refusal(call("cap" to "+".repeat(43))))
        assertEquals("exp not after t0", PushOpenError.BadCall, refusal(call("exp" to 1_765_357_200_000)))
    }

    /** The hub stamps alerts with `t0` too: an alert with it opens as an alert; any other call field refuses it. */
    @Test
    fun anAlertWithT0OpensAndOtherCallFieldsRefuseIt() {
        val opened = open(alert())
        assertEquals(PushKind.ALERT, opened.payload.kind)
        assertEquals(1_765_357_200_000, opened.payload.t0)
        assertNull(opened.call)
        assertNull(opened.confirm)
        for (field in listOf("exp", "cap", "api")) {
            assertEquals("an alert with $field", PushOpenError.BadCall, refusal(alert(field to callFields[field])))
        }
        // A test alert with `t0` opens as an alert; a test call with every call field rings.
        assertNull(open(alert("kind" to "test")).call)
        assertNotNull(open(call("kind" to "test")).call)
    }

    @Test
    fun theApiMustBeItsHubs() {
        val others = listOf(
            "https://evil.example.net/api/notify/public/v1", "https://hub.example.com/api/notify/public/v2",
            "https://hub.example.com/x/api/notify/public/v1", "http://hub.example.com/api/notify/public/v1",
            "https://hub.example.com:8443/api/notify/public/v1", "https://hub.example.com",
            "https://evil.example.net@hub.example.com/api/notify/public/v1", "$api/", "/api/notify/public/v1",
            // PUSH.md: `hub` + the path, so no second slash (the Swift check lets it through).
            "https://hub.example.com//api/notify/public/v1",
        )
        for (other in others) {
            assertEquals(other, PushOpenError.WrongApi, refusal(call("api" to other)))
            assertEquals("confirm: $other", PushOpenError.WrongApi, refusal(confirm("api" to other)))
        }
    }

    @Test
    fun aConfirmationOpensToItsReferenceAndNeedsItsFields() {
        val opened = open(confirm())
        assertNull(opened.call)
        assertEquals("4821", opened.payload.code)
        assertEquals(
            PushConfirmRef(hub, "ntf_1", entry.deviceId, cap, "vault", Instant.ofEpochSecond(1_765_357_245)),
            opened.confirm,
        )
        assertEquals(api, opened.confirm!!.api)
        for (field in listOf("cap", "exp", "module", "api")) {
            assertEquals("without $field", PushOpenError.BadCall, refusal(confirm(field to null)))
        }
        assertEquals("a short cap", PushOpenError.BadCall, refusal(confirm("cap" to "abc")))
    }

    @Test
    fun aLinkMustBeHttpsWithoutHiddenCharacters() {
        val hidden = listOf(0x0A, 0x7F, 0x200B, 0x202E, 0x2028, 0x2029, '"'.code, '\\'.code)
            .map { "https://example.com/a" + String(Character.toChars(it)) + "b" }
        val bad = listOf("http://example.com/x", "javascript:alert(1)", "familyhub://open", "https://", "https:///x",
            "https:example.com", "not a url", "https://hub.example.com@evil.example/x", "https://user:pw@example.com/") +
            hidden
        for (url in bad) assertEquals(url, PushOpenError.BadUrl, refusal(alert("url" to url)))
        for (url in listOf("HTTPS://example.com/ok", "https://example.com/route?id=42&lang=ru#x")) {
            assertEquals(url, open(alert("url" to url)).payload.url)
        }
    }

    @Test
    fun nothingPrintsTheKeyTheCapabilityOrTheText() {
        val call = open(call("speech" to "a secret text"))
        val confirm = open(confirm("title" to "a secret text"))
        val registered = entry.withSecret("a-secret-of-the-device")
        for (text in listOf(
            "$call", "${call.call}", "${call.payload}", "$confirm", "${confirm.confirm}", "$entry", "$registered",
        )) {
            assertFalse(text, cap in text || "secret" in text || "7, 7" in text)
        }
        val refused = assertThrows(PushOpenException::class.java) { open(call("cap" to "leaked-capability")) }
        assertFalse(refused.toString(), "leaked" in refused.stackTraceToString())
    }

    @Test
    fun anEntryRefusesAMalformedIdOrKey() {
        assertThrows(IllegalArgumentException::class.java) { PushDeviceEntry("short", hub, ByteArray(32)) }
        assertThrows(IllegalArgumentException::class.java) { PushDeviceEntry("dAlice-iPhone-000001", hub, ByteArray(31)) }
    }

    private companion object {
        const val BUNDLE = "com.devxpro.familyhub"
    }
}
