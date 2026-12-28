package familyhub.hubkit.discovery

import familyhub.hubkit.client.HubOrigin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The discovery document and the app's decision about a hub.
 *
 * Ported from `ios/HubKit/Tests/HubKitTests/Discovery/DiscoveryTests.swift` (family-hub v1.11.0): one test per Swift
 * test that does not need the network, the Swift arguments as the loops' cases. The tests that send a request
 * (`theFetch`, `aFetchThatGetsNoAnswerThrows`, `checkAndAClientFromTheDocument`) are `HubClient`'s: here only their
 * parts that read a body or decide are kept.
 */
class DiscoveryTest {
    private val hub = origin("https://hub.example.org")

    private fun origin(text: String): HubOrigin = HubOrigin.parse(text) ?: throw AssertionError("not an origin: $text")

    private fun doc(json: String = NATIVE): DiscoveryDocument =
        Discovery.parse(json) ?: throw AssertionError("not a document: $json")

    private fun verdict(
        document: DiscoveryDocument,
        linkOrigin: HubOrigin = hub,
        requirements: DiscoveryRequirements = DiscoveryRequirements.Current,
    ) = Discovery.verdict(DiscoveryFetch.Document(document), linkOrigin, requirements)

    private fun DiscoveryDocument.withGatekeeper(change: (DiscoveryDocument.Gatekeeper) -> DiscoveryDocument.Gatekeeper) =
        copy(gatekeeper = change(gatekeeper))

    // The Swift tests

    @Test
    fun theExampleDecodes() {
        val d = doc()

        assertEquals("Family Hub", d.name)
        assertEquals(1, d.apiLevel)
        assertEquals("X-Family-Hub", d.gatekeeper.csrfHeader)
        assertEquals("hub.example.org", d.gatekeeper.rpId)
        assertEquals("familyhub", d.app?.scheme)
        assertEquals(hub, d.origin)
    }

    /** `watch_alerts` (hub v1.9.0): the hub takes a watch's own alert token. A missing key is false. */
    @Test
    fun watchAlertsIsFalseUnlessSaid() {
        val old = doc()
        assertTrue(!old.push && !old.watchAlerts)
        val tail = "\"app\": {\"scheme\""
        val on = doc(NATIVE.replace(tail, "\"push\": true, \"watch_alerts\": true, $tail"))
        assertTrue(on.push && on.watchAlerts)
        val off = doc(NATIVE.replace(tail, "\"push\": true, \"watch_alerts\": false, $tail"))
        assertTrue(off.push && !off.watchAlerts)
        val v180 = doc(NATIVE.replace(tail, "\"push\": true, $tail"))
        assertTrue(v180.push && !v180.watchAlerts)
    }

    /** `tab_pages` and `form_fields` (hub v1.13.0 and later). A missing key is false and no types. */
    @Test
    fun tabPagesAndFormFieldsAreReadWhenSaid() {
        val on = doc(withTop("\"tab_pages\": true, \"form_fields\": [\"textarea\", \"emoji\", \"choice\", \"people\"]"))
        assertTrue(on.tabPages)
        assertEquals(listOf("textarea", "emoji", "choice", "people"), on.formFields)

        for (old in listOf(doc(), doc(withTop("\"tab_pages\": null, \"form_fields\": null")))) {
            assertFalse(old.tabPages)
            assertEquals(emptyList<String>(), old.formFields)
        }
    }

    /** `fcm` (hub v1.22.0 and later): the hub pushes to an Android phone. A missing key is false. */
    @Test
    fun fcmIsReadWhenSaid() {
        val said = doc(withTop("\"fcm\": true"))
        assertTrue(said.fcm)
        assertTrue("the snapshot keeps it", Discovery.parse(DiscoveryJson.write(said).toString())!!.fcm)
        assertFalse(doc().fcm)
    }

    /** `live` (hub v1.18.0 and later). A missing key is false. */
    @Test
    fun liveIsReadWhenSaid() {
        assertTrue(doc(withTop("\"live\": true")).live)
        assertFalse(doc().live)
    }

    @Test
    fun aTabPagesOfAnotherTypeIsNotADocument() {
        for (value in listOf("\"true\"", "1", "[]", "{}")) {
            assertNull(value, Discovery.parse(withTop("\"tab_pages\": $value")))
        }
    }

    @Test
    fun aFormFieldsOfAnotherTypeIsNoTypes() {
        for (value in listOf("\"textarea\"", "1", "true", "{}", "[1]", "[\"textarea\", null]", "[\"textarea\", []]")) {
            assertEquals(value, emptyList<String>(), doc(withTop("\"form_fields\": $value")).formFields)
        }
    }

    @Test
    fun unknownFormFieldNamesAreKept() {
        val d = doc(withTop("\"form_fields\": [\"textarea\", \"hologram\", \"\"]"))

        assertEquals(listOf("textarea", "hologram", ""), d.formFields)
        assertEquals(DiscoveryVerdict.Ok(d), verdict(d))
    }

    private fun withTop(members: String): String =
        NATIVE.replace("\"name\": \"Family Hub\",", "\"name\": \"Family Hub\", $members,")

    @Test
    fun appLinksMayBeNullOrHalfSet() {
        val none = doc(
            NATIVE.replace(
                "\"app\": {\"scheme\": \"familyhub\", \"app_store_url\": \"https://apps.apple.com/app/id0000000000\"}",
                "\"app\": null",
            ),
        )
        assertNull(none.app)
        val half = doc(
            NATIVE.replace("\"app_store_url\": \"https://apps.apple.com/app/id0000000000\"", "\"app_store_url\": null")
                .replace("\"version\": \"1.5.0\"", "\"version\": \"1.5.0-dev\""),
        )
        assertEquals("familyhub", half.app?.scheme)
        assertNull(half.app?.appStoreUrl)
        assertEquals("1.5.0-dev", half.version)
    }

    @Test
    fun theVerdicts() {
        val d = doc()
        assertEquals(DiscoveryVerdict.Ok(d), verdict(d))
        assertEquals(DiscoveryVerdict.HubTooOld(null), Discovery.verdict(DiscoveryFetch.Missing, hub))
        assertEquals(DiscoveryVerdict.NotAHub, Discovery.verdict(DiscoveryFetch.NotAHub, hub))

        val old = d.copy(apiLevel = 0)
        assertEquals(DiscoveryVerdict.HubTooOld(old), verdict(old))
        val oldNative = d.withGatekeeper { it.copy(nativeLevel = 0) }
        assertEquals(DiscoveryVerdict.HubTooOld(oldNative), verdict(oldNative))

        val newer = d.copy(apiLevel = 2)
        assertEquals(DiscoveryVerdict.AppTooOld(newer), verdict(newer))
        val newerNative = d.withGatekeeper { it.copy(nativeLevel = 2) }
        assertEquals(DiscoveryVerdict.AppTooOld(newerNative), verdict(newerNative))
        // An app that knows level 2 takes it.
        assertEquals(
            DiscoveryVerdict.Ok(newer),
            verdict(newer, requirements = DiscoveryRequirements(maxApiLevel = 2)),
        )

        val closed = d.withGatekeeper { it.copy(nativeSessions = false) }
        assertEquals(DiscoveryVerdict.NotAllowed(closed), verdict(closed))

        val elsewhere = origin("https://demo.example.net")
        assertEquals(
            DiscoveryVerdict.OriginMismatch(expected = elsewhere, found = "https://hub.example.org"),
            verdict(d, linkOrigin = elsewhere),
        )
        // The same origin written differently matches.
        val upper = d.withGatekeeper { it.copy(publicUrl = "https://HUB.example.org:443/") }
        assertEquals(DiscoveryVerdict.Ok(upper), verdict(upper))

        val broken = listOf<(DiscoveryDocument.Gatekeeper) -> DiscoveryDocument.Gatekeeper>(
            { it.copy(publicUrl = "http://hub.example.org") },
            { it.copy(publicUrl = "https://hub.example.org/app") },
            { it.copy(sessionScheme = "Bearer") },
            { it.copy(csrfHeader = "") },
            { it.copy(csrfHeader = "X Family") },
        )
        for (change in broken) assertEquals(DiscoveryVerdict.NotAHub, verdict(d.withGatekeeper(change)))
    }

    /**
     * A hub cannot name a domain that is not its own: the RP ID is the host of `public_url` or a parent of it at a
     * label boundary. Otherwise the app would ask the system for the passkeys of another site on its behalf.
     */
    @Test
    fun anRpIdThatIsNotTheHostOrItsParentIsNotAHub() {
        val rpIds = listOf(
            "evil.net", // another domain
            "ample.org", // a suffix of the host that is not at a label boundary
            "hub.example.org.evil.net", // longer than the host
            "app.hub.example.org", // a child of the host
            "org", // a single label
            "", // empty
            "192.0.2.1", // an IP address
            "Example.org", // not canonical (upper case)
            "example.org.", // a trailing dot
            "hub.example.org:443", // not a domain name
        )
        for (rpId in rpIds) {
            val d = doc().withGatekeeper { it.copy(rpId = rpId) }
            assertEquals(rpId, DiscoveryVerdict.NotAHub, verdict(d))
        }
    }

    @Test
    fun theHostOrAParentDomainIsAnRpId() {
        for (rpId in listOf("hub.example.org", "example.org")) {
            val d = doc().withGatekeeper { it.copy(rpId = rpId) }
            assertEquals(rpId, DiscoveryVerdict.Ok(d), verdict(d))
        }
    }

    /** A hub on another origin that declares another domain's RP ID is not a hub at all. */
    @Test
    fun aHubCannotClaimAnotherDomainsRpId() {
        val evil = origin("https://evil.example.net")
        val d = doc(NATIVE.replace("https://hub.example.org", "https://evil.example.net"))
            .withGatekeeper { it.copy(rpId = "hub.example.org") }

        assertEquals(DiscoveryVerdict.NotAHub, verdict(d, linkOrigin = evil))
    }

    @Test
    fun aPortedHubMayUseItsHostOrAParent() {
        val ported = origin("https://hub.example.org:8443")
        val d = doc(NATIVE.replace("https://hub.example.org", "https://hub.example.org:8443"))
        assertEquals(DiscoveryVerdict.Ok(d), verdict(d, linkOrigin = ported))

        val parent = d.withGatekeeper { it.copy(rpId = "example.org") }
        assertEquals(DiscoveryVerdict.Ok(parent), verdict(parent, linkOrigin = ported))
    }

    /** The parts of `theFetch` that read a body: the request, the `404` and the content type are `HubClient`'s. */
    @Test
    fun theBodyOfAnAnswerIsTheDocumentOrNotAHub() {
        assertEquals(DiscoveryFetch.Document(doc()), Discovery.read(NATIVE.encodeToByteArray()))
        assertEquals(DiscoveryFetch.NotAHub, Discovery.read("<html>a blog</html>".encodeToByteArray()))
        assertEquals(DiscoveryFetch.NotAHub, Discovery.read("{\"name\":\"Something else\"}".encodeToByteArray()))
        assertEquals("/.well-known/family-hub", Discovery.PATH)
    }

    /** The part of `checkAndAClientFromTheDocument` that decides: a document of another origin is a mismatch. */
    @Test
    fun aDocumentOfAnotherOriginIsAMismatch() {
        val other = doc(NATIVE.replace("hub.example.org", "other.example.org"))

        val v = verdict(other, linkOrigin = hub)

        assertTrue("expected a mismatch, got $v", v is DiscoveryVerdict.OriginMismatch)
        assertEquals("https://other.example.org", (v as DiscoveryVerdict.OriginMismatch).found)
        assertEquals(hub, v.expected)
    }

    // App Connect on Android: `app_attest` and `android_key_attestation`

    @Test
    fun appConnectIsUnavailableOnAHubThatTakesOnlyAppAttest() {
        val attested = doc().withGatekeeper { it.copy(appConnect = true, appAttest = true) }

        assertFalse(attested.gatekeeper.appConnectAvailable)
        // The hub is still usable: a device link, an invite, a recovery link and the key sign-in ask for no attestation.
        assertEquals(DiscoveryVerdict.Ok(attested), verdict(attested))
    }

    @Test
    fun appConnectIsAvailableWhereTheExchangeTakesAndroidsAttestationOrNone() {
        val gatekeeper = doc().gatekeeper

        assertTrue(gatekeeper.copy(appConnect = true, appAttest = false).appConnectAvailable)
        assertFalse(gatekeeper.copy(appConnect = true, appAttest = true).appConnectAvailable)
        assertFalse(gatekeeper.copy(appConnect = false, appAttest = false).appConnectAvailable)
        assertFalse(gatekeeper.copy(appConnect = false, appAttest = true).appConnectAvailable)
        assertTrue(gatekeeper.copy(appConnect = true, androidKeyAttestation = true).appConnectAvailable)
        // What the hub asks of iPhones does not matter then.
        assertTrue(gatekeeper.copy(appConnect = true, appAttest = true, androidKeyAttestation = true).appConnectAvailable)
        assertFalse(gatekeeper.copy(appConnect = false, androidKeyAttestation = true).appConnectAvailable)
    }

    /** The page uses a link up before the exchange looks at the attestation, so such a hub's links stay with the app. */
    @Test
    fun aLinkOpensOnThePageOnlyWhereNoAttestationIsWanted() {
        val gatekeeper = doc().gatekeeper

        assertTrue(gatekeeper.copy(appConnect = true).appConnectTakesLinks)
        assertFalse(gatekeeper.copy(appConnect = false).appConnectTakesLinks)
        assertFalse(gatekeeper.copy(appConnect = true, appAttest = true).appConnectTakesLinks)
        assertFalse(gatekeeper.copy(appConnect = true, androidKeyAttestation = true).appConnectTakesLinks)
        assertFalse(gatekeeper.copy(appConnect = true, appAttest = true, androidKeyAttestation = true).appConnectTakesLinks)
    }

    @Test
    fun theFlagsAreOffWhenTheKeysAreMissing() {
        val gatekeeper = doc().gatekeeper

        assertFalse(gatekeeper.appConnect)
        assertFalse(gatekeeper.appAttest)
        assertFalse(gatekeeper.appConnectAvailable)
        val on = doc(NATIVE.replace("\"recovery\": true", "\"recovery\": true, \"app_connect\": true, \"app_attest\": true"))
        assertTrue(on.gatekeeper.appConnect)
        assertTrue(on.gatekeeper.appAttest)
        assertFalse(on.gatekeeper.appConnectAvailable)
        assertFalse(on.gatekeeper.androidKeyAttestation)
        val android = doc(NATIVE.replace("\"recovery\": true", "\"recovery\": true, \"app_connect\": true, \"android_key_attestation\": true"))
        assertTrue(android.gatekeeper.androidKeyAttestation)
        assertTrue(android.gatekeeper.appConnectAvailable)
    }

    // Reading: the rules of Swift's Codable

    @Test
    fun aRequiredKeyThatIsMissingOrOfAnotherTypeIsNotADocument() {
        val broken = listOf(
            NATIVE.replace("\"name\": \"Family Hub\",", ""),
            NATIVE.replace("\"name\": \"Family Hub\"", "\"name\": 7"),
            NATIVE.replace("\"name\": \"Family Hub\"", "\"name\": null"),
            NATIVE.replace("\"version\": \"1.5.0\",", ""),
            NATIVE.replace("\"api_level\": 1", "\"api_level\": \"1\""),
            NATIVE.replace("\"api_level\": 1", "\"api_level\": 1.5"),
            NATIVE.replace("\"api_level\": 1,", ""),
            NATIVE.replace("\"native_level\": 1,", ""),
            NATIVE.replace("\"public_url\": \"https://hub.example.org\",", ""),
            NATIVE.replace("\"rp_id\": \"hub.example.org\",", ""),
            NATIVE.replace("\"csrf_header\": \"X-Family-Hub\",", ""),
            NATIVE.replace("\"session_scheme\": \"Session\",", ""),
            NATIVE.replace("\"gatekeeper\": {", "\"gatekeeper_\": {"),
            NATIVE.replace("\"gatekeeper\": {", "\"gatekeeper\": [] ,\"x\": {"),
        )
        for (json in broken) assertNull(json, Discovery.parse(json))
    }

    @Test
    fun anOptionalKeyOfAnotherTypeIsNotADocumentButNullIsMissing() {
        val tail = "\"app\": {\"scheme\""
        assertNull(Discovery.parse(NATIVE.replace(tail, "\"push\": \"true\", $tail")))
        assertNull(Discovery.parse(NATIVE.replace(tail, "\"push\": 1, $tail")))
        assertNull(Discovery.parse(NATIVE.replace("\"recovery\": true", "\"recovery\": \"yes\"")))
        assertNull(Discovery.parse(NATIVE.replace("\"app\": {\"scheme\": \"familyhub\"", "\"app\": {\"scheme\": 1")))
        assertNull(
            Discovery.parse(
                NATIVE.replace(
                    "\"app\": {\"scheme\": \"familyhub\", \"app_store_url\": \"https://apps.apple.com/app/id0000000000\"}",
                    "\"app\": []",
                ),
            ),
        )
        val nulls = doc(NATIVE.replace(tail, "\"push\": null, \"confirm\": null, $tail").replace("\"recovery\": true", "\"recovery\": null"))
        assertFalse(nulls.push)
        assertFalse(nulls.confirm)
        assertFalse(nulls.gatekeeper.recovery)
    }

    @Test
    fun unknownKeysAreIgnored() {
        val extra = doc(NATIVE.replace("\"name\": \"Family Hub\",", "\"name\": \"Family Hub\", \"future\": {\"a\": [1, 2]},"))

        assertEquals(doc(), extra)
    }

    @Test
    fun textThatIsNotAJsonObjectIsNotADocument() {
        for (text in listOf("", "null", "[]", "42", "\"Family Hub\"", "{", "{\"name\":", "<html></html>", "404 page not found")) {
            assertNull(text, Discovery.parse(text))
        }
        assertEquals(DiscoveryFetch.NotAHub, Discovery.read(ByteArray(0)))
    }

    @Test
    fun bytesThatAreNotUtf8AreNotADocument() {
        val good = NATIVE.encodeToByteArray()
        // A lone lead byte (0xC3) inside the name's string, in an otherwise complete document: a lenient decoder would
        // read this as a document with a replacement character, a strict one refuses it.
        val at = NATIVE.indexOf("Family Hub") + "Family".length
        val bad = good.copyOfRange(0, at) + byteArrayOf(0xC3.toByte()) + good.copyOfRange(at, good.size)

        assertNull(Discovery.parse(bad))
        assertEquals(DiscoveryFetch.NotAHub, Discovery.read(bad))
        assertNotNull(Discovery.parse(good))
        // The same text decoded leniently is a document: the refusal is the decoder's.
        assertNotNull(Discovery.parse(bad.decodeToString()))
    }

    @Test
    fun aHeaderNameIsAnRfc9110Token() {
        for (name in listOf("X-Family-Hub", "x", "A1", "!#$%&'*+-.^_`|~", "a".repeat(64))) {
            assertTrue(name, Discovery.isHeaderName(name))
        }
        for (name in listOf("", " ", "X Family", "X:Family", "X-Родина", "a".repeat(65), "X-Family\n", "(X)", "a,b", "é")) {
            assertFalse(name, Discovery.isHeaderName(name))
        }
    }

    // Recorded answers of a real hub

    private fun fixture(name: String): String {
        val stream = javaClass.getResourceAsStream("/discovery/$name") ?: throw AssertionError("no fixture $name")
        return stream.use { it.readBytes() }.decodeToString()
    }

    /** `hub-v1.11.0-default.json`: a default hub with the app's links; see the fixtures' README. */
    @Test
    fun theDefaultAnswerOfHubV1110Parses() {
        val d = doc(fixture("hub-v1.11.0-default.json"))

        val expected = DiscoveryDocument(
            name = "Family Hub",
            version = "1.11.0",
            apiLevel = 1,
            gatekeeper = DiscoveryDocument.Gatekeeper(
                nativeLevel = 1,
                publicUrl = "https://hub.example.org",
                rpId = "hub.example.org",
                csrfHeader = "X-Family-Hub",
                sessionScheme = "Session",
                nativeSessions = true,
                deviceLinks = true,
                recovery = true,
                appConnect = true,
                appAttest = true,
            ),
            app = DiscoveryDocument.AppLinks(scheme = "familyhub", appStoreUrl = "https://apps.apple.com/app/id0000000000"),
            push = true,
            watchAlerts = true,
            tabPins = true,
            confirm = true,
        )
        assertEquals(expected, d)
        assertEquals(DiscoveryVerdict.Ok(d), verdict(d))
        // This hub takes App Attest alone: App Connect is not for an Android app.
        assertFalse(d.gatekeeper.appConnectAvailable)
    }

    @Test
    fun aHubWithoutAppLinksAnswersNullAndTheAppAttestDefault() {
        val d = doc(fixture("hub-v1.11.0-no-app-links.json"))

        assertNull(d.app)
        assertTrue(d.gatekeeper.appConnect)
        assertTrue(d.gatekeeper.appAttest)
        assertFalse(d.gatekeeper.appConnectAvailable)
        assertEquals(DiscoveryVerdict.Ok(d), verdict(d))
    }

    @Test
    fun aHubWithAppAttestNoneLeavesTheKeyOutAndAppConnectIsAvailable() {
        val text = fixture("hub-v1.11.0-attest-none.json")
        assertFalse(text.contains("app_attest"))

        val d = doc(text)

        assertTrue(d.gatekeeper.appConnect)
        assertFalse(d.gatekeeper.appAttest)
        assertTrue(d.gatekeeper.appConnectAvailable)
        assertEquals(DiscoveryDocument.AppLinks(scheme = "familyhub", appStoreUrl = null), d.app)
        assertEquals(DiscoveryVerdict.Ok(d), verdict(d))
    }

    @Test
    fun everyRecordedAnswerReadsFromBytesAndIsOkForItsOrigin() {
        for (name in listOf("default", "no-app-links", "attest-none")) {
            val bytes = javaClass.getResourceAsStream("/discovery/hub-v1.11.0-$name.json")!!.use { it.readBytes() }

            val fetch = Discovery.read(bytes)

            assertTrue(name, fetch is DiscoveryFetch.Document)
            assertTrue(name, Discovery.verdict(fetch, hub) is DiscoveryVerdict.Ok)
            assertTrue(name, Discovery.verdict(fetch, origin("https://hub.example.net")) is DiscoveryVerdict.OriginMismatch)
        }
    }

    internal companion object {
        /** NATIVE.md's example. */
        val NATIVE = """
            {
              "name": "Family Hub",
              "version": "1.5.0",
              "api_level": 1,
              "gatekeeper": {
                "native_level": 1,
                "public_url": "https://hub.example.org",
                "rp_id": "hub.example.org",
                "csrf_header": "X-Family-Hub",
                "session_scheme": "Session",
                "native_sessions": true,
                "device_links": true,
                "recovery": true
              },
              "app": {"scheme": "familyhub", "app_store_url": "https://apps.apple.com/app/id0000000000"}
            }
        """.trimIndent()
    }
}
