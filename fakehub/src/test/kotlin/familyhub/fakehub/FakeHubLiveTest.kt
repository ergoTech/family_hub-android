package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.live.LiveClose
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveEvent
import familyhub.hubkit.live.LiveFieldKind
import familyhub.hubkit.live.LiveFocus
import familyhub.hubkit.live.LiveInput
import familyhub.hubkit.live.LiveKey
import familyhub.hubkit.live.LiveMessage
import familyhub.hubkit.live.LiveModuleState
import familyhub.hubkit.live.LiveNotice
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The fake browser module's live screens: `FakeHubLiveTests` and the fake module's part of `LiveWatchTests`
 * (`fh:ios/HubKit/Tests/HubKitTests/Live/`, family-hub v1.22.0), and what only this app's fake does.
 */
class FakeHubLiveTest {
    private fun hub(live: Boolean = true) =
        FakeHub(conditions = FakeHub.Conditions(live = live)).apply { offerTabElements(FakeHub.ElementsSample.Handoff) }

    private suspend fun FakeHub.open(session: String = FakeHub.LIVE_HANDOFF) = openLive("school", session)

    /** The next event that is not a frame. */
    private suspend fun LiveConnection.next(): LiveEvent =
        withTimeout(5_000) { events.first { (it as? LiveEvent.Message)?.message !is LiveMessage.Frame } }

    private suspend fun LiveConnection.said(): LiveMessage = (next() as LiveEvent.Message).message

    private fun state(state: String, reason: String = "") = LiveMessage.State(LiveModuleState(state, reason))

    /** The viewer in control, after the module's first messages. */
    private suspend fun FakeHub.control(): LiveConnection = open().also { c -> repeat(3) { c.next() } }

    private fun error(block: suspend () -> Unit): HubError = runBlocking {
        try {
            block()
        } catch (e: HubError) {
            return@runBlocking e
        }
        fail("no HubError")
        error("unreachable")
    }

    @Test
    fun discoverySaysLiveUnlessItIsAnOlderHub() = runBlocking {
        assertTrue((hub().discovery() as DiscoveryFetch.Document).document.live)
        assertFalse((hub(live = false).discovery() as DiscoveryFetch.Document).document.live)
        assertEquals(HubErrorCode.NotFound, error { hub(live = false).open() }.code)
    }

    @Test
    fun aViewerGetsTheWordsMetaStateAndFramesAndItsDoneEndsTheSession() = runBlocking {
        val hub = hub()
        val c = hub.open()
        val first = mutableListOf<LiveMessage>()
        while (first.lastOrNull() !is LiveMessage.Frame) first += (c.events.first() as LiveEvent.Message).message
        assertEquals(LiveMessage.Session("Your assistant says: “Solve the captcha on shop.example.net and tap “Done””"), first[0])
        assertEquals("Sklep Przykład — logowanie", (first[1] as LiveMessage.Meta).meta.title)
        assertEquals(state("live"), first[2])
        c.send(LiveInput.Pointer(LiveInput.Phase.Down, 0.5, 0.5))
        assertTrue(c.send(LiveInput.Done))
        val rest = withTimeout(5_000) { c.events.toList() }.filter { (it as? LiveEvent.Message)?.message !is LiveMessage.Frame }
        assertEquals(listOf(LiveEvent.Message(state("done")), LiveEvent.Closed(LiveClose(LiveClose.ENDED, "over"))), rest)
        assertEquals(listOf(LiveInput.Pointer(LiveInput.Phase.Down, 0.5, 0.5), LiveInput.Done), hub.liveInputs())
        assertNull("the assistant goes on: its request leaves the tab", hub.tab("school", "en").attention)
        assertEquals("over for a viewer that comes later", LiveEvent.Closed(LiveClose(LiveClose.ENDED)), hub.open().next())
    }

    /** A click into a field sends `focus`, a click elsewhere a blur, Tab the next field; nothing while the focus stays. */
    @Test
    fun aClickIntoAFieldSendsFocus() = runBlocking {
        val hub = hub()
        val c = hub.control()
        val (email, password) = FakePage.FIELDS
        val at = email.rect!!
        fun click(x: Double, y: Double) = c.send(LiveInput.Pointer(LiveInput.Phase.Up, x, y))
        click(at.midX, at.midY)
        click(at.midX + 0.01, at.midY)
        c.send(LiveInput.Key(LiveInput.KeyPhase.Down, LiveKey.Tab))
        c.send(LiveInput.Key(LiveInput.KeyPhase.Up, LiveKey.Tab))
        click(0.01, 0.9)
        click(0.02, 0.9)
        assertEquals(listOf(email, password, LiveFocus.BLUR), List(3) { (c.said() as LiveMessage.Focus).focus })
        assertEquals(LiveFieldKind.Email to LiveFieldKind.Password, email.kind to password.kind)
        c.close()
    }

    @Test
    fun thePageTakesTextKeysAndScrolls() = runBlocking {
        val hub = hub()
        val c = hub.control()
        c.send(LiveInput.Text("lost: no field has the focus"))
        val email = FakePage.FIELDS[0].rect!!
        c.send(LiveInput.Pointer(LiveInput.Phase.Up, email.midX, email.midY))
        c.send(LiveInput.Text("a😀"))
        c.send(LiveInput.Key(LiveInput.KeyPhase.Down, LiveKey.Backspace))
        c.send(LiveInput.Wheel(0.5, 0.5, 0.0, 120.0))
        assertEquals("a", hub.livePage().fields[0])
        assertEquals(120, hub.livePage().scroll)
        assertEquals("the field moved with the page", email.y - 0.15, hub.livePage().focus.rect!!.y, 1e-9)
        c.send(LiveInput.Reload)
        assertEquals(FakePage(), hub.livePage())
        c.close()
    }

    @Test
    fun aPasteIsAnsweredOnceAfterItsLastPart() = runBlocking {
        val hub = hub()
        val c = hub.control()
        suspend fun notice(): LiveNotice {
            while (true) (c.said() as? LiveMessage.Notice)?.let { return it.notice }
        }
        c.send(LiveInput.Paste("a", 1, 2))
        c.send(LiveInput.Paste("b", 2, 2))
        assertEquals(LiveNotice.NothingFocused, notice())
        val code = FakePage.FIELDS[FakePage.CODE].rect!!
        c.send(LiveInput.Pointer(LiveInput.Phase.Up, code.midX, code.midY))
        c.send(LiveInput.Paste("1234", 1, 2))
        c.send(LiveInput.Paste("5678", 2, 2))
        assertEquals(LiveNotice.PastePartial(6, 8), notice())
        assertEquals("123456", hub.livePage().fields[FakePage.CODE])
        val email = FakePage.FIELDS[0].rect!!
        c.send(LiveInput.Pointer(LiveInput.Phase.Up, email.midX, email.midY))
        c.send(LiveInput.Paste("alice@example.net", 1, 1))
        assertEquals(LiveNotice.PasteDone, notice())
        c.close()
    }

    @Test
    fun anAddressOpensIsRefusedOrFails() = runBlocking {
        val hub = hub()
        val c = hub.control()
        c.send(LiveInput.Navigate("news.example.net/today"))
        assertEquals("https://news.example.net/today", (c.said() as LiveMessage.Meta).meta.url)
        for (refused in listOf("file:///etc/passwd", "javascript:alert(1)", "localhost:8080", "two words")) {
            c.send(LiveInput.Navigate(refused))
            assertEquals(refused, LiveMessage.Notice(LiveNotice.AddressRefused), c.said())
        }
        c.send(LiveInput.Navigate("nowhere.invalid"))
        assertEquals(LiveMessage.Notice(LiveNotice.NavigateFailed), c.said())
        assertEquals("the old page stays", "https://news.example.net/today", hub.livePage().url)
        c.close()
    }

    /** Watch → take → done → watch, all on one line; the person's input goes nowhere while they watch. */
    @Test
    fun aWatchScreenTakesAndHandsBackOnTheSameLine() = runBlocking {
        val hub = hub()
        val c = hub.open(FakeHub.LIVE_WATCH)
        assertEquals("its words are the viewer's own", LiveMessage.Session(""), c.said())
        assertTrue(c.said() is LiveMessage.Meta)
        assertEquals(state("watching"), c.said())
        c.send(LiveInput.Wheel(0.5, 0.5, 0.0, 120.0))
        assertEquals(0, hub.livePage(FakeHub.LIVE_WATCH).scroll)
        suspend fun next(): LiveMessage {
            while (true) c.said().let { if (it !is LiveMessage.Tap) return it }
        }
        c.send(LiveInput.Take)
        assertEquals(state("live"), next())
        c.send(LiveInput.Done)
        assertEquals(state("watching"), next())
        c.send(LiveInput.Take)
        assertEquals(state("live"), next())
        assertEquals(1, hub.liveOpens(FakeHub.LIVE_WATCH))
        c.close()
    }

    @Test
    fun aHandOffWhileWatchingIsLiveWithItsReason() = runBlocking {
        val hub = hub()
        hub.setLiveScript(FakeLiveScript.Watch(handoffAfterMs = 10), FakeHub.LIVE_WATCH)
        val c = hub.open(FakeHub.LIVE_WATCH)
        val states = mutableListOf<LiveMessage>()
        while (states.size < 2) c.said().let { if (it is LiveMessage.State) states += it }
        assertEquals(listOf(state("watching"), state("live", "handoff")), states)
        c.close()
    }

    @Test
    fun theAssistantClicksWhileThePersonWatches() = runBlocking {
        val hub = hub()
        val c = hub.open(FakeHub.LIVE_WATCH)
        while (true) {
            val tap = c.said() as? LiveMessage.Tap ?: continue
            assertEquals(FakePage.picture(0).let { LiveMessage.Tap(it.midX, it.midY) }, tap)
            break
        }
        c.close()
    }

    @Test
    fun aSecondViewerClosesTheFirst() = runBlocking {
        val hub = hub()
        val first = hub.control()
        val second = hub.control()
        assertEquals(LiveEvent.Closed(LiveClose(LiveClose.REPLACED)), first.next())
        assertFalse(first.send(LiveInput.Done))
        assertTrue(second.send(LiveInput.Reload))
        second.close()
    }

    @Test
    fun aScriptedEndCarriesItsCode() = runBlocking {
        val hub = hub()
        hub.setLiveScript(FakeLiveScript.Ends(LiveClose.LIMITS, "idle", afterMs = 10))
        val c = hub.control()
        assertEquals(LiveEvent.Closed(LiveClose(LiveClose.LIMITS, "idle")), c.next())
    }

    @Test
    fun aModuleOrASessionThePersonMayNotSeeIsACloseCode() = runBlocking {
        val hub = hub()
        assertEquals(LiveEvent.Closed(LiveClose(LiveClose.UNKNOWN)), hub.open("l-00000000000000ff").next())
        assertEquals("no live screens there", LiveEvent.Closed(LiveClose(LiveClose.UNKNOWN)), hub.openLive("photos", FakeHub.LIVE_HANDOFF).next())
        assertEquals("no such module", LiveEvent.Closed(LiveClose(LiveClose.ACCESS)), hub.openLive("browser", FakeHub.LIVE_HANDOFF).next())
        assertEquals(HubErrorCode.NotFound, error { hub.open("l-x") }.code)
        hub.forgetSession()
        assertEquals(HubErrorCode.NoSession, error { hub.open() }.code)
    }

    @Test
    fun refusalsAndDropsAreTheScripts() = runBlocking {
        val hub = hub()
        hub.setLiveScript(FakeLiveScript.Refuses(HubError(HubErrorCode.RateLimited, 429)))
        assertEquals(HubErrorCode.RateLimited, error { hub.open() }.code)
        assertEquals(0, hub.liveOpens())
        hub.setLiveScript(FakeLiveScript.Drops())
        assertEquals(LiveEvent.Closed(LiveClose(LiveClose.ABNORMAL)), hub.control().next())
        assertEquals(HubErrorCode.Offline, error { hub.open() }.code)
    }
}
