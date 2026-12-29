package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.DemoWords
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.tabs.ModuleTab
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AccountModule
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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
 * C4: the assistants' links, ChatGPT's sheet, Claude's hand-off to the system, and the browser-key step in a Custom Tab.
 * The cases of `AssistantConnectTests` (`fh:ios/FamilyHubTests/Services/AssistantConnectTests.swift`, family-hub
 * v1.17.1), with the browser as a recording fake.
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

        /** The person goes to another app, or to the computer, and comes back. */
        suspend fun leaveAndReturn() {
            connector.leftApp()
            connector.becameActive()
        }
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
        assertEquals("%D0%A9%D0%BE%D0%B4%D0%B5%D0%BD%D0%BD%D0%B8%D0%BA", AssistantLinks.encodeURIComponent("Щоденник"))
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

    // ChatGPT's sheet

    @Test
    fun chatGPTShowsItsSheetWithTheAddressAndOpensNothing() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(schoolUrl, r.connector.chatGPTSheet?.address)
        assertNull(r.connector.pending)
        // No link of any kind, and the tap itself copies nothing.
        assertTrue(r.opener.opened.isEmpty())
        assertTrue(r.browser.opened.isEmpty())
        assertTrue(r.copied.isEmpty())
        assertFalse(r.connector.handedOff)
    }

    @Test
    fun theSheetsCopyButtonCopiesTheAddressAndConfirms() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        val sheet = r.connector.chatGPTSheet!!
        assertNull(sheet.copied)
        assertEquals(0, sheet.copies)
        sheet.copy(sheet.address)
        assertEquals(listOf(schoolUrl), r.copied)
        assertEquals(schoolUrl, sheet.copied)
        assertEquals(1, sheet.copies)
        sheet.resetCopied()
        assertNull(sheet.copied)
        sheet.copy(sheet.address)
        assertEquals(2, r.copied.size)
        assertEquals(2, sheet.copies)
    }

    @Test
    fun onlyTheBundlesSheetAsksForAName() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertNull("ChatGPT names a service by itself", r.connector.chatGPTSheet?.name)

        val bundleUrl = "https://hub.example.org/mcp/all"
        r.connector.connect(AssistantKind.ChatGPT, ServiceCard(card.module!!.copy(id = "all", name = "Family Hub", mcpUrl = bundleUrl)))
        val sheet = r.connector.chatGPTSheet!!
        assertEquals("Family Hub" to bundleUrl, sheet.name to sheet.address)
        sheet.copy("Family Hub")
        assertEquals(listOf("Family Hub"), r.copied)
        assertEquals("Family Hub", sheet.copied)
    }

    @Test
    fun anOpenSheetCopiesThroughTheScreenThereIs() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        val sheet = r.connector.chatGPTSheet!!
        // The activity is made again under the open sheet: the new screen sets its own clipboard.
        val later = mutableListOf<String>()
        r.connector.copy = { later += it }
        sheet.copy(sheet.address)
        assertTrue(r.copied.isEmpty())
        assertEquals(listOf(schoolUrl), later)
    }

    @Test
    fun closingTheSheetOpensTheConnectSectionAndReadsTheConnections() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(0, r.connector.returns)
        assertEquals(0, r.refreshes)
        r.connector.chatGPTSheetClosed()
        assertNull(r.connector.chatGPTSheet)
        assertEquals(1, r.connector.returns)
        assertEquals(1, r.refreshes)
        // The activity is made again (a rotation): the person has gone nowhere yet.
        r.connector.becameActive()
        assertEquals(1, r.refreshes)
        // They add the connector on a computer and come back: read once more, then not again.
        r.leaveAndReturn()
        r.leaveAndReturn()
        assertEquals(2, r.refreshes)
        assertEquals(2, r.connector.returns)
    }

    @Test
    fun aSheetClosedTwiceIsClosedOnce() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.chatGPTSheetClosed()
        // «Done» and a swipe at once: the second one finds no sheet.
        r.connector.chatGPTSheetClosed()
        assertEquals(1, r.connector.returns)
        assertEquals(1, r.refreshes)
    }

    // Claude

    @Test
    fun theConnectorKeepsTheManifestsNameWhenTheTabIsCalledOtherwise() = runBlocking {
        val r = rig()
        val titled = ServiceCard(card.module!!.copy(tab = ModuleTab(mapOf("en" to "Diary", "uk" to "Щоденник"), "school")))
        assertEquals("Щоденник", titled.name("uk"))
        r.connector.connect(AssistantKind.Claude, titled)
        assertEquals(listOf(claudeLink), r.opener.opened)
    }

    @Test
    fun claudeCopiesSilently() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.Claude, card)
        assertEquals(listOf(schoolUrl), r.copied)
        assertNull(r.connector.chatGPTSheet)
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
        r.connector.chatGPTSheetClosed()
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertTrue(r.opener.opened.isEmpty())
        assertTrue(r.browser.opened.isEmpty())
    }

    @Test
    fun returningFromClaudeRefreshesOnce() = runBlocking {
        val r = rig()
        r.leaveAndReturn()
        assertEquals(0, r.refreshes)
        r.connector.connect(AssistantKind.Claude, card)
        r.leaveAndReturn()
        r.leaveAndReturn()
        assertEquals(1, r.refreshes)
    }

    @Test
    fun comingBackFromAnAssistantIsCountedForTheConnectSection() = runBlocking {
        val r = rig()
        assertEquals(0, r.connector.returns)
        r.leaveAndReturn()
        assertEquals("the app was resumed without an assistant's page opened", 0, r.connector.returns)
        r.connector.connect(AssistantKind.Claude, card)
        r.leaveAndReturn()
        assertEquals(1, r.connector.returns)
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.leaveAndReturn()
        assertEquals("the sheet is still open", 1, r.connector.returns)
        r.connector.chatGPTSheetClosed()
        assertEquals("ChatGPT's sheet closed", 2, r.connector.returns)
    }

    @Test
    fun aLinkNothingTookLeavesNoHandOffToWaitFor() = runBlocking {
        val r = rig()
        r.opener.takes = false
        r.connector.connect(AssistantKind.Claude, card)
        assertFalse(r.connector.handedOff)
        r.leaveAndReturn()
        assertEquals(0, r.refreshes)
        assertEquals(0, r.connector.returns)
    }

    // The demo

    /** ChatGPT's sheet shows (nothing leaves the device); Claude is explained: its link would lead to a made-up hub. */
    @Test
    fun theDemoShowsChatGPTsSheetAndExplainsClaude() = runBlocking {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val outside = AppModel(FakeAppEnvironment(emptyList(), language = { "en" }), scope)
        outside.enterDemo(DemoWords())
        val demo = outside.demo!!
        val connector = AssistantConnector(demo.active!!)
        val opener = RecordingOpener().also { connector.opener = it }
        val copied = mutableListOf<String>()
        connector.copy = { copied += it }

        connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(schoolUrl, connector.chatGPTSheet?.address)
        assertNull(demo.demoNote)

        connector.connect(AssistantKind.Claude, card)
        assertEquals(R.string.demo_cant_claude, demo.demoNote)
        assertTrue(opener.opened.isEmpty())
        assertTrue("nothing is copied", copied.isEmpty())
        scope.cancel()
    }

    @Test
    fun anAppKeyHubWithABrowserKeyGoesStraightOn() = runBlocking {
        val r = rig()
        r.connector.connect(AssistantKind.Claude, card)
        assertNull(r.connector.pending)
        assertTrue(r.browser.opened.isEmpty())
        assertEquals(1, r.opener.opened.size)
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertNull(r.connector.pending)
        assertNotNull(r.connector.chatGPTSheet)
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
    fun theKeyIsSavedInTheCustomTabThenChatGPTsSheetShows() = runBlocking {
        val r = rig(appKeyOnly = true)
        r.browser.onOpen = { r.keys.saved = true }
        r.connector.connect(AssistantKind.ChatGPT, card)
        assertEquals(AssistantKind.ChatGPT, r.connector.pending?.assistant)
        assertNull("the key step comes first", r.connector.chatGPTSheet)
        r.connector.addBrowserKey()
        // The device link opened in the browser, nothing else.
        assertEquals(1, r.browser.opened.size)
        assertTrue(r.browser.opened[0].contains("/join#t="))
        assertNull(r.connector.pending)
        assertEquals(schoolUrl, r.connector.chatGPTSheet?.address)
        assertTrue(r.opener.opened.isEmpty())
    }

    @Test
    fun closingTheBrowserWithoutAKeyShowsNoSheet() = runBlocking {
        val r = rig(appKeyOnly = true)
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.addBrowserKey()
        assertEquals(1, r.browser.opened.size)
        assertNull(r.connector.pending)
        assertNull(r.connector.chatGPTSheet)
        assertNull("leaving is the person's own choice", r.connector.error)
        assertTrue("the unused link is withdrawn", r.app.fake.deviceLinks().isEmpty())
    }

    @Test
    fun aScreenThatTookOverKeepsWhatItSetWhenTheOldOneIsGone() = runBlocking {
        val r = rig(appKeyOnly = true)
        val newer = RecordingBrowser()
        // The new screen sets its own before the old one's dispose runs.
        r.connector.browser = newer
        r.connector.detach(r.browser)
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.addBrowserKey()
        assertEquals(1, newer.opened.size)
        // The screen that is on screen going away leaves nothing behind.
        r.connector.detach(newer)
        r.connector.connect(AssistantKind.ChatGPT, card)
        r.connector.addBrowserKey()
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
        assertFalse(BrowserKeyStep.isNeeded(made.hub))
        connector.connect(AssistantKind.ChatGPT, card)
        assertNull(connector.pending)
        assertNotNull(connector.chatGPTSheet)
    }

    /** A hub whose passkeys cannot be read. */
    private class Unreadable(private val fake: FakeHub) : HubApi by fake {
        override suspend fun passkeys(): List<Passkey> = throw HubError(HubErrorCode.Internal, 500, "boom")
    }
}
