package familyhub.hubkit.live

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.InMemorySessionStore
import familyhub.hubkit.client.client
import familyhub.hubkit.client.hubError
import familyhub.hubkit.client.testIdentity
import familyhub.hubkit.client.tokenA
import familyhub.hubkit.testing.TestHub
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ConnectException
import java.util.Collections
import java.util.concurrent.CountDownLatch

/**
 * `LiveConnectionTests` (`fh:ios/HubKit/Tests/HubKitTests/Live/LiveConnectionTests.swift`, family-hub v1.22.0): the
 * viewer's WebSocket against a hub on MockWebServer over TLS, so what OkHttp sends and how it reports the hub's close
 * codes is checked, not assumed.
 */
class LiveConnectionTest {
    private val hub = TestHub()
    private val session = "l-0123456789abcdef"
    private val jpeg = TestJpegs.of(64, 40)
    private val meta = """{"t":"meta","w":1280,"h":800,"title":"Sklep","url":"https://shop.example.net/"}"""
    private val metaEvent = message(LiveMessage.Meta(LiveMeta(LiveSize(1280, 800), "Sklep", "https://shop.example.net/")))

    private val received: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val closedByViewer = CountDownLatch(1)

    @After
    fun close() = hub.close()

    private fun message(m: LiveMessage) = LiveEvent.Message(m)

    /** The hub takes the upgrade and does [script]. */
    private fun serve(script: (WebSocket) -> Unit = {}) = hub.answer {
        MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = script(webSocket)

            override fun onMessage(webSocket: WebSocket, text: String) {
                received += text
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (code == LiveClose.NORMAL) closedByViewer.countDown()
                webSocket.close(code, null)
            }
        }).build()
    }

    private suspend fun open() = hub.client(signedIn = true).openLive("browser", session)

    private suspend fun LiveConnection.all(): List<LiveEvent> = withTimeout(5_000) { events.toList() }

    private suspend fun eventually(what: String, condition: () -> Boolean) {
        repeat(250) {
            if (condition()) return
            delay(20)
        }
        throw AssertionError(what)
    }

    @Test
    fun theUpgradeIsTheViewersRouteWithTheSessionAndNoOrigin() = runBlocking {
        serve { it.close(LiveClose.REPLACED, null) }
        open().all()
        val r = hub.last
        assertEquals("GET", r.method)
        assertEquals("${hub.origin}/api/account/modules/browser/live/$session", r.url.toString())
        assertEquals("websocket", r.headers["Upgrade"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertEquals(testIdentity.userAgent, r.headers["User-Agent"])
        for (never in listOf("Origin", "Cookie", "Sec-Fetch-Site", "X-Family-Hub")) assertNull(never, r.headers[never])
    }

    @Test
    fun idsOfAnotherFormAreNeverSent() {
        val client = hub.client(signedIn = true)
        assertEquals(HubErrorCode.Invalid, hubError { client.openLive("browser", "l-1") }.code)
        assertEquals(HubErrorCode.Invalid, hubError { client.openLive("../x", session) }.code)
        assertTrue(hub.requests.isEmpty())
    }

    @Test
    fun messagesComeInOrderAndTheCloseCodeEndsThem() = runBlocking {
        serve {
            it.send("""{"t":"session","title":"Your assistant says: “Solve the captcha”"}""")
            it.send(meta)
            it.send("""{"t":"state","state":"live"}""")
            it.send((byteArrayOf(LiveWire.FRAME_TYPE) + jpeg).toByteString())
            it.send("""{"t":"surprise"}""")
            it.send(byteArrayOf(7, 1, 2).toByteString())
            it.close(LiveClose.REPLACED, "replaced")
        }
        assertEquals(
            listOf(
                message(LiveMessage.Session("Your assistant says: “Solve the captcha”")), metaEvent,
                message(LiveMessage.State(LiveModuleState("live"))), message(LiveMessage.Frame(jpeg)),
                LiveEvent.Closed(LiveClose(LiveClose.REPLACED, "replaced")),
            ),
            open().all(),
        )
    }

    /** The hub's `session` comes first; a module's forged one after it never reaches the viewer, with a byte order mark or without. */
    @Test
    fun aForgedSessionAfterTheHubsIsDropped() = runBlocking {
        serve {
            it.send("""{"t":"session","title":"The hub's"}""")
            it.send(meta)
            it.send("${Char(0xFEFF)}{\"t\":\"session\",\"title\":\"FORGED\"}")
            it.send("""{"t":"session","title":"FORGED too"}""")
            it.close(LiveClose.ENDED, null)
        }
        assertEquals(
            listOf(message(LiveMessage.Session("The hub's")), metaEvent, LiveEvent.Closed(LiveClose(LiveClose.ENDED))),
            open().all(),
        )
    }

    @Test
    fun aSessionAfterAFrameIsDropped() = runBlocking {
        serve {
            it.send((byteArrayOf(LiveWire.FRAME_TYPE) + jpeg).toByteString())
            it.send("""{"t":"session","title":"FORGED"}""")
            it.close(LiveClose.ENDED, null)
        }
        assertEquals(listOf(message(LiveMessage.Frame(jpeg)), LiveEvent.Closed(LiveClose(LiveClose.ENDED))), open().all())
    }

    @Test
    fun everyCloseCodeOfTheHubReachesTheViewer() = runBlocking {
        for ((code, reason) in listOf(4000 to "", 4001 to "", 4002 to "", 4003 to "", 4004 to "", 4008 to "idle", 4009 to "", 1001 to "")) {
            serve { it.close(code, reason) }
            assertEquals("$code", listOf(LiveEvent.Closed(LiveClose(code, reason))), open().all())
        }
    }

    @Test
    fun theInputGoesAsJsonTextInOrder() = runBlocking {
        serve()
        val c = open()
        assertTrue(c.send(LiveInput.Pointer(LiveInput.Phase.Down, 0.5, 0.25)))
        assertTrue(c.send(LiveInput.Text("4821 09")))
        assertFalse("past the limit", c.send(LiveInput.Text("a".repeat(5000))))
        assertTrue(c.send(LiveInput.Done))
        eventually("three inputs") { received.size == 3 }
        assertEquals(
            listOf("""{"button":"left","phase":"down","t":"pointer","x":0.5,"y":0.25}""", """{"t":"text","text":"4821 09"}""", """{"t":"done"}"""),
            received.toList(),
        )
        c.close()
    }

    /** The line goes without a close frame: the viewer reads a drop, its calm reconnect. */
    @Test
    fun aDroppedLineIsAbnormal() = runBlocking {
        serve { it.cancel() }
        assertEquals(listOf(LiveEvent.Closed(LiveClose(LiveClose.ABNORMAL))), open().all())
    }

    /** The viewer leaves: what it sent before still goes, no event comes after it, and the hub sees the normal close. */
    @Test
    fun closingEndsTheEventsQuietly() = runBlocking {
        serve { ws -> repeat(100) { ws.send(meta) } }
        val c = open()
        assertTrue(c.send(LiveInput.Done))
        c.close()
        assertTrue(c.all().isEmpty())
        eventually("the hub sees the close") { closedByViewer.count == 0L }
        assertEquals(listOf("""{"t":"done"}"""), received.toList())
        assertFalse(c.send(LiveInput.Done))
        c.close()
    }

    @Test
    fun nothingListeningIsUnreachableOrOffline() {
        val port = hub.origin
        val client = hub.client(signedIn = true)
        val offline = hub.client(signedIn = true, isOnline = { false })
        hub.close()
        assertEquals("$port", HubErrorCode.Unreachable, hubError { client.openLive("browser", session) }.code)
        assertEquals(HubErrorCode.Offline, hubError { offline.openLive("browser", session) }.code)
    }

    @Test
    fun aHubThatDoesNotAnswerTheUpgradeIsUnreachableInTime() {
        hub.answer { Thread.sleep(2_000); MockResponse.Builder().code(500).build() }
        val client = hub.client(signedIn = true)
        val request = client.liveRequest("browser", session)
        assertEquals(
            HubErrorCode.Unreachable,
            hubError { WebSocketLiveConnection.open(client.http, request, isOnline = { true }, timeoutMs = 100) }.code,
        )
    }

    @Test
    fun aCancelledOpeningLeavesNoSocket() = runBlocking {
        hub.answer { Thread.sleep(500); MockResponse.Builder().code(500).build() }
        val opening = launch { open() }
        delay(100)
        opening.cancel(CancellationException("the screen went"))
        opening.join()
        assertTrue(opening.isCancelled)
    }

    @Test
    fun refusalsBeforeTheUpgradeAreTheHubsErrors() {
        fun refused(status: Int, vararg headers: Pair<String, String>): HubError {
            hub.answer { TestHub.json(status, """{"error":"x"}""", *headers) }
            return hubError { open() }
        }
        assertEquals(HubErrorCode.Forbidden, refused(403).code)
        assertEquals(HubErrorCode.NotFound, refused(404).code)
        val limited = refused(429, "Retry-After" to "7")
        assertEquals(HubErrorCode.RateLimited to 7, limited.code to limited.retryAfter)
        assertEquals(HubErrorCode.Unreachable, refused(502).code)
        assertEquals("a redirect is never followed", HubErrorCode.Unreachable, refused(302, "Location" to "https://other.example.org/").code)
        val offline = WebSocketLiveConnection.upgradeError(null, null, ConnectException(), online = false) as HubError
        assertEquals(HubErrorCode.Offline, offline.code)
    }

    /** As for every other call: the hub says the session ended, so this device forgets it. */
    @Test
    fun aHubThatEndedTheSessionTakesItFromTheDevice() {
        val store = InMemorySessionStore()
        val client = hub.client(store, signedIn = true)
        hub.answer { TestHub.json(401, """{"error":"no_session"}""") }
        assertEquals(HubErrorCode.NoSession, hubError { client.openLive("browser", session) }.code)
        assertNull(client.currentSession())
        assertNull(store.session(hub.origin, "per_a"))
    }
}
