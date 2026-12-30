package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.client
import familyhub.hubkit.client.testIdentity
import familyhub.hubkit.push.CallRetry
import familyhub.hubkit.push.PublicNotifyClient
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/**
 * A confirmation over HTTP (`fh:docs/PUSH.md`, "Confirmations" and "Session routes"): the cases of
 * `ConfirmWireTests.swift` (`fh:ios/HubKit/Tests/HubKitTests/Confirm`, family-hub v1.23.0), over [TestHub]'s real TLS.
 */
class ConfirmWireTest {
    private val hub = TestHub()
    private val api = PublicNotifyClient(testIdentity, hub.http)

    @After
    fun close() = hub.close()

    private fun ref(id: String) = PushConfirmRef(hub.origin, id, DEVICE, CAP, "vault", null)

    @Test
    fun theDocumentIsFetchedWithTheCapabilityAlone() = runBlocking {
        hub.answer { json(200, document(""","lines":null,"unknown":{"a":1}""")) }
        val document = api.confirmation(ref("ntf_k3v7q2m9x4b8c1d5"))
        val r = hub.last
        assertEquals("GET", r.method)
        assertEquals("/api/notify/public/v1/confirms/ntf_k3v7q2m9x4b8c1d5", r.url.encodedPath)
        assertEquals("cap=$CAP", r.url.encodedQuery)
        assertNull(r.headers["Authorization"])
        assertTrue(document.isOpen && document.moduleName == "Vault")
        val item = document.item!!
        assertEquals(emptyList<String>(), item.lines)
        assertNull(item.bundle ?: item.mint ?: item.trust)
        assertEquals(Instant.parse("2027-01-15T08:02:00Z"), item.expires)
        assertNull("the public route names none", document.cap)
    }

    @Test
    fun aBundleATrustAndAMintAreReadWhole() = runBlocking {
        val receiver = """{"id":"rcv_1","name":"Mac","identity":"aWQ","key":"a2V5","key_exp":1800000300,"key_nonce":"n","key_sig":"c2ln"}"""
        hub.answer {
            json(
                200,
                document(
                    ""","bundle":{"form":"add","value":"fhd1.x","expect":{"site":"https://a.example"},"receiver":$receiver,""" +
                        """"context":"{}","show":15},"trust":{"id":"rcv_2","name":"Pi","identity":"cGk"},""" +
                        """"mint":{"form":"add","values":{"login":"a"},"generate":{"password":{"length":20,"symbols":"basic",""" +
                        """"min":8,"max":32,"max_consecutive":2,"pattern":"^.*$"}},"bound":{"site":"s"},"receiver":$receiver}""",
                ),
            )
        }
        val item = api.confirmation(ref("ntf_a")).item!!
        val whom = ConfirmReceiver("rcv_1", "Mac", "aWQ", "a2V5", 1_800_000_300, "n", "c2ln")
        assertEquals(ConfirmBundleRef("add", "fhd1.x", mapOf("site" to "https://a.example"), whom, "{}", 15), item.bundle)
        assertEquals(ConfirmTrust("rcv_2", "Pi", "cGk"), item.trust)
        assertEquals(
            ConfirmMint(
                "add", mapOf("login" to "a"), mapOf("password" to GenerateRule(20, "basic", 8, 32, 2, "^.*$")),
                mapOf("site" to "s"), whom, "",
            ),
            item.mint,
        )
    }

    /** What the phone cannot do without: the answer is unreadable, never half a request. */
    @Test
    fun aReceiverWithoutItsKeyMakesTheAnswerUnreadable() = runBlocking {
        hub.answer { json(200, document(""","bundle":{"form":"add","value":"v","receiver":{"id":"r","name":"Mac"}}""")) }
        try {
            api.confirmation(ref("ntf_a"))
            fail("no HubError")
        } catch (e: HubError) {
            assertFalse("the error quotes nothing", e.toString().contains("Mac"))
        }
    }

    @Test
    fun theSessionReadsItForOneDevice() = runBlocking {
        hub.answer { json(200, document("").dropLast(1) + ""","cap":"$CAP"}""") }
        val document = hub.client(signedIn = true).confirmDocument("ntf_a", DEVICE)
        assertEquals("/api/me/confirms/ntf_a", hub.last.url.encodedPath)
        assertEquals("device=$DEVICE", hub.last.url.encodedQuery)
        assertTrue(hub.last.headers["Authorization"].orEmpty().startsWith("Session "))
        assertEquals(CAP, document.cap)
        assertFalse("the capability is in no log", document.toString().contains(CAP))
    }

    @Test
    fun theAnswerIsPostedAndA409OrA410AreOutcomes() = runBlocking {
        hub.answer {
            when (it.url.pathSegments.dropLast(1).last()) {
                "ntf_decided" -> json(409, """{"error":"decided","state":"denied"}""")
                "ntf_expired" -> json(410, """{"error":"expired"}""")
                else -> noContent()
            }
        }
        val item = ConfirmItem(
            id = "vault:x", account = "acc_a", person = "per_b", title = "Send?", code = "4821", requires = "any",
            createdAt = "2027-01-15T08:00:00Z", expiresAt = "2099-01-15T08:02:00Z",
        )
        fun request(id: String) =
            ConfirmRequest.make(ConfirmDocument("open", hub.origin.string, id, "vault", null, item), ref(id))
        val answer = ConfirmAnswerBody(
            CAP, DEVICE, ConfirmDecision.APPROVED, decidedAt = 1_800_000_042_123, deviceKey = "DsZfSBcO76c880Ox1H834Q", sig = "c2ln",
        )
        suspend fun send(id: String) = ConfirmEngine.send(answer, request(id), api, CallRetry(sleep = {}))

        assertEquals(ConfirmSendOutcome.Taken, send("ntf_ok"))
        val r = hub.last
        assertEquals("POST", r.method)
        assertEquals("/api/notify/public/v1/confirms/ntf_ok/answer", r.url.encodedPath)
        assertNull(r.headers["Authorization"])
        assertEquals(
            HubJson.parse(
                """{"cap":"$CAP","device":"$DEVICE","decision":"approved","decided_at":1800000042123,""" +
                    """"device_key":"DsZfSBcO76c880Ox1H834Q","sig":"c2ln"}""",
            ),
            HubJson.parse(r.body!!.utf8()),
        )
        assertEquals(ConfirmSendOutcome.Decided("denied"), send("ntf_decided"))
        assertEquals(ConfirmSendOutcome.Expired, send("ntf_expired"))
    }

    private fun document(more: String) =
        """{"state":"open","hub":"https://hub.example.org","id":"ntf_a","module":"vault","module_name":"Vault",""" +
            """"item":{"id":"vault:lr_7","acc":"acc_a","person":"per_b","kind":"confirm","title":"Send?","code":"4821",""" +
            """"requires":"any","created_at":"2027-01-15T08:00:00Z","expires_at":"2027-01-15T08:02:00Z"$more}}"""

    private companion object {
        const val DEVICE = "dAlice-Pixel-000001"
        const val CAP = "Y2FwYWJpbGl0eS1vZi10aGlzLWRldmljZS0wMDAwMDE"
    }
}
