package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI
import java.time.Instant

/**
 * C4: the assistants' links, the copy, the Custom Tab and the system opener, and the browser-key step. The cases of
 * `AssistantConnectTests` (`fh:ios/FamilyHubTests/Services/AssistantConnectTests.swift`, family-hub v1.11.0), with the
 * browser as a recording fake.
 */
class AssistantConnectTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** A Custom Tab that records what it was asked to open and closes at once. */
    private class RecordingBrowser : InAppBrowser {
        val opened = mutableListOf<String>()

        /** The links opened as one-time secrets. */
        val sensitive = mutableListOf<String>()

        /** What the person does in the browser before closing it. */
        var onOpen: suspend () -> Unit = {}

        override suspend fun open(url: String, sensitive: Boolean) {
            opened += url
            if (sensitive) this.sensitive += url
            onOpen()
        }
    }

    /** An opener that records what it was asked to open, and whether something takes it. */
    private class RecordingOpener(var takes: Boolean = true) : UrlOpener {
        val opened = mutableListOf<String>()

        override fun open(url: String): Boolean {
            opened += url
            return takes
        }
    }

    /** The hub's passkeys, plus the one the browser saves from the device link once [saved]. */
    private class BrowserKeys(private val fake: FakeHub) : HubApi by fake {
        var saved = false

        override suspend fun passkeys(): List<Passkey> =
            fake.passkeys() + if (saved) listOf(Passkey("pk_browser", "Google Password Manager", Instant.now())) else emptyList()
    }

    private class Rig(
        val app: FamilyApp,
        val connector: AssistantConnector,
        val browser: RecordingBrowser,
        val opener: RecordingOpener,
        val keys: BrowserKeys,
    ) {
        val copied = mutableListOf<String>()
        var refreshes = 0
    }

    /** [appKeyOnly]: the viewer keeps only the app's own key. */
    private fun rig(appKeyOnly: Boolean = false, scenario: Scenario = Scenario.Default): Rig = runBlocking {
        lateinit var keys: BrowserKeys
        val made = FamilyApp.make(scenario, stepUpFresh = true, client = { BrowserKeys(it).also { k -> keys = k } }).also { app = it }
        if (appKeyOnly) {
            made.fake.deletePasskey("pk_iphone")
            made.fake.deletePasskey("pk_mac")
        }
        val connector = AssistantConnector(made.hub)
        val browser = RecordingBrowser()
        val opener = RecordingOpener()
        val rig = Rig(made, connector, browser, opener, keys)
        connector.browser = browser
        connector.opener = opener
        connector.copy = { rig.copied += it }
        connector.refresh = { rig.refreshes++ }
        rig
    }

    private val card = ServiceCard(
        module = AccountModule(
            "school", "School diary", description = "", enabled = true, configured = true, healthy = true,
            mcpUrl = "https://hub.example.org/mcp/school",
        ),
    )
    private val schoolUrl = "https://hub.example.org/mcp/school"
    private val claudeLink = AssistantLinks.claude("School diary", schoolUrl)

    // Links

    @Test
    fun encodingIsJavaScriptsEncodeURIComponent() {
        assertEquals(
            "https%3A%2F%2Fhub.example.org%2Fmcp%2Fschool%3Fx%3D1%26y%3D2",
            AssistantLinks.encodeURIComponent("https://hub.example.org/mcp/school?x=1&y=2"),
        )
        assertEquals("a%20b!*'()~-_.", AssistantLinks.encodeURIComponent("a b!*'()~-_."))
        assertEquals("%D0%94%D0%BD%D0%B5%D0%B2%D0%BD%D0%B8%D0%BA", AssistantLinks.encodeURIComponent("Дневник"))
        // A character outside the BMP is one UTF-8 sequence, not two surrogates.
        assertEquals("%F0%9F%93%9A", AssistantLinks.encodeURIComponent("📚"))
    }

    @Test
    fun claudesLinkFillsInTheNameAndTheAddress() {
        assertEquals(
            "https://claude.ai/customize/connectors?modal=add-custom-connector" +
                "&connectorName=School%20diary&connectorUrl=https%3A%2F%2Fhub.example.org%2Fmcp%2Fschool",
            AssistantLinks.claude("School diary", schoolUrl),
        )
        assertEquals("https://chatgpt.com/plugins", AssistantConnector.url(AssistantKind.ChatGPT, card))
        assertEquals(claudeLink, AssistantConnector.url(AssistantKind.Claude, card))
    }

    // The browser-key step's rule

    @Test
    fun theStepAppliesOnlyToAnAppKeyHubWithoutABrowserKey() {
        val appKey = Passkey("pk_app", "Family Hub AI", Instant.now(), app = "Family Hub AI")
        val browserKey = Passkey("pk_mac", "Mac", Instant.now())
        assertTrue(BrowserKeyStep.applies(deviceLinks = true, passkeys = listOf(appKey)))
        assertFalse(BrowserKeyStep.applies(deviceLinks = true, passkeys = listOf(appKey, browserKey)))
        assertFalse(BrowserKeyStep.applies(deviceLinks = false, passkeys = listOf(appKey)))
    }

    // Connecting

    @Test
    fun chatGPTCopiesTheAddressSaysSoAndOpensItsPage() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(listOf(schoolUrl), r.copied)
        assertEquals(AssistantFlash.Copied("ChatGPT"), r.connector.flash)
        assertEquals(listOf("https://chatgpt.com/plugins"), r.browser.opened)
        assertNull(r.connector.pending)
    }

    @Test
    fun claudeCopiesSilently() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.Claude, card)
        assertEquals(listOf(schoolUrl), r.copied)
        assertNull(r.connector.flash)
        assertTrue(r.browser.opened.isEmpty())
    }

    @Test
    fun claudeGoesToTheSystemOpenerNotTheBrowser() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.Claude, card)
        assertEquals(listOf(claudeLink), r.opener.opened)
        assertEquals("claude.ai", URI(r.opener.opened.first()).host)
        assertTrue(r.browser.opened.isEmpty())
    }

    @Test
    fun chatGPTNeverUsesTheSystemOpener() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(listOf("https://chatgpt.com/plugins"), r.browser.opened)
        assertTrue(r.opener.opened.isEmpty())
    }

    @Test
    fun returningFromClaudeRefreshesOnce() = runBlocking {
        val r = rig()
        r.connector.becameActive()
        assertEquals(0, r.refreshes)
        r.connector.connect(AssistantKind.Claude, card)
        r.connector.becameActive()
        r.connector.becameActive()
        assertEquals(1, r.refreshes)
    }

    @Test
    fun comingBackFromAnAssistantIsCountedForTheConnectSection() = runBlocking {
        val r = rig()
        assertEquals(0, r.connector.returns)
        r.connector.becameActive()
        assertEquals("the app was resumed without an assistant's page opened", 0, r.connector.returns)
        r.connector.connect(AssistantKind.Claude, card)
        r.connector.becameActive()
        assertEquals(1, r.connector.returns)
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals("the Custom Tab closed", 2, r.connector.returns)
    }

    @Test
    fun returningAfterChatGPTDoesNotRefresh() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.becameActive()
        assertEquals(0, r.refreshes)
    }

    @Test
    fun aLinkNothingTookLeavesNoHandOffToWaitFor() = runBlocking {
        val r = rig()
        r.opener.takes = false
        r.connector.connect(AssistantKind.Claude, card)
        assertFalse(r.connector.handedOff)
        r.connector.becameActive()
        assertEquals(0, r.refreshes)
        assertEquals(0, r.connector.returns)
    }

    @Test
    fun anAppKeyHubWithABrowserKeyGoesStraightOn() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.Claude, card)
        assertNull(r.connector.pending)
        assertTrue(r.browser.opened.isEmpty())
        assertEquals(1, r.opener.opened.size)
    }

    @Test
    fun anAppKeyOnlyPersonIsOfferedTheBrowserKeyFirst() = runBlocking {
        val r = rig(appKeyOnly = true)
        r.connector.connect(AssistantKind.Claude, card)
        assertEquals(AssistantKind.Claude, r.connector.pending?.assistant)
        assertTrue(r.browser.opened.isEmpty())
        assertTrue(r.opener.opened.isEmpty())
        // The person closes the browser without saving a key: the link is withdrawn, the assistant does not open.
        r.connector.addBrowserKey()
        assertEquals(1, r.browser.opened.size)
        assertTrue(r.browser.opened.first().startsWith("https://hub.example.org/join#t="))
        assertNull(r.connector.pending)
        assertTrue(r.opener.opened.isEmpty())
        assertFalse(r.connector.handedOff)
        assertTrue(r.app.fake.deviceLinks().isEmpty())
    }

    @Test
    fun theBrowserKeyStepComesFirstThenClaudeOpensInTheApp() = runBlocking {
        val r = rig(appKeyOnly = true)
        // In the browser the person saves a passkey from the device link.
        r.browser.onOpen = { r.keys.saved = true }
        r.connector.connect(AssistantKind.Claude, card)
        assertEquals(AssistantKind.Claude, r.connector.pending?.assistant)
        assertTrue(r.opener.opened.isEmpty())
        r.connector.addBrowserKey()
        assertEquals(1, r.browser.opened.size)
        assertTrue(r.browser.opened.first().startsWith("https://hub.example.org/join#t="))
        assertEquals("the device link is a one-time secret", r.browser.opened, r.browser.sensitive)
        assertEquals(listOf(claudeLink), r.opener.opened)
        assertTrue(r.connector.handedOff)
        assertNull(r.connector.pending)
        // The link was spent by the browser: the step withdraws nothing but a link left unused.
        assertNull(r.connector.error)
        assertEquals(1, r.app.fake.deviceLinks().size)
    }

    @Test
    fun theBrowserKeyStepComesFirstThenChatGPTOpensInTheCustomTab() = runBlocking {
        val r = rig(appKeyOnly = true)
        r.browser.onOpen = { r.keys.saved = true }
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.addBrowserKey()
        assertEquals(2, r.browser.opened.size)
        assertTrue(r.browser.opened[0].contains("/join#t="))
        assertEquals("https://chatgpt.com/plugins", r.browser.opened[1])
        assertTrue(r.opener.opened.isEmpty())
    }

    @Test
    fun chatGPTsPageIsNotASecret() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertTrue(r.browser.sensitive.isEmpty())
    }

    @Test
    fun aScreenThatTookOverKeepsWhatItSetWhenTheOldOneIsGone() = runBlocking {
        val r = rig()
        val newer = RecordingBrowser()
        // The new screen sets its own before the old one's dispose runs.
        r.connector.browser = newer
        r.connector.detach(r.browser)
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(listOf("https://chatgpt.com/plugins"), newer.opened)
        // The screen that is on screen going away leaves nothing behind.
        r.connector.detach(newer)
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(1, newer.opened.size)
    }

    @Test
    fun theBrowserAskedIsTheOneThereIsWhenTheLinkIsReady() = runBlocking {
        val r = rig(appKeyOnly = true)
        r.connector.connect(AssistantKind.ChatGPT, card)
        // The activity is made again while the step-up is asked: the new screen sets another browser.
        val remade = RecordingBrowser()
        r.app.fake.expireStepUp()
        r.app.env.verifier.hold = kotlinx.coroutines.CompletableDeferred()
        val adding = kotlinx.coroutines.GlobalScope.launch(kotlinx.coroutines.Dispatchers.Unconfined) { r.connector.addBrowserKey() }
        r.connector.browser = remade
        r.app.env.verifier.hold!!.complete(Unit)
        adding.join()
        assertTrue(r.browser.opened.isEmpty())
        assertEquals(1, remade.opened.size)
    }

    @Test
    fun aCancelledStepUpKeepsTheBrowserKeyStepOpen() = runBlocking {
        val r = rig(appKeyOnly = true)
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.app.fake.expireStepUp()
        r.app.env.verifier.failure = PasskeyError.CANCELLED
        r.connector.addBrowserKey()
        assertNotNull(r.connector.pending)
        assertNull(r.connector.error)
        assertTrue(r.browser.opened.isEmpty())
        assertFalse(r.connector.addingKey)
    }

    @Test
    fun aHubsRefusalEndsTheStepAndIsSaid() = runBlocking {
        val r = rig(appKeyOnly = true)
        // Five links wait already: the hub refuses a sixth with a conflict.
        repeat(5) { r.app.fake.createDeviceLink() }
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.addBrowserKey()
        assertNull(r.connector.pending)
        assertEquals(HubErrorCode.Conflict, (r.connector.error as HubError).code)
        assertTrue(r.browser.opened.isEmpty())
        assertFalse(r.connector.addingKey)
    }

    @Test
    fun aFailedReadOfThePasskeysSaysNoAndTheConnectionGoesOn() = runBlocking {
        val made = FamilyApp.make(Scenario.Default, stepUpFresh = true, client = { Unreadable(it) }).also { app = it }
        val connector = AssistantConnector(made.hub)
        val browser = RecordingBrowser()
        connector.browser = browser
        assertFalse(BrowserKeyStep.isNeeded(made.hub))
        connector.connect(AssistantKind.ChatGPT, card)
        assertNull(connector.pending)
        assertEquals(listOf("https://chatgpt.com/plugins"), browser.opened)
    }

    /** A hub whose passkeys cannot be read. */
    private class Unreadable(private val fake: FakeHub) : HubApi by fake {
        override suspend fun passkeys(): List<Passkey> = throw HubError(HubErrorCode.Internal, 500, "boom")
    }
}
