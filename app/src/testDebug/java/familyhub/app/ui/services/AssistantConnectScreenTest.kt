package familyhub.app.ui.services

import familyhub.app.ui.offTheBar
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTextExactly
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * C4 on the service page, through the whole app on a `FakeHub`: the two Connect buttons and the hint, ChatGPT's sheet,
 * Claude's link and the address copied with it, and the browser-key step for a person who has only the app's own key.
 * ChatGPT's sheet follows `ChatGPTSheetUITests` (`fh:ios/FamilyHubUITests/`, family-hub v1.17.1).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class AssistantConnectScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** Opens the school diary's page with its connect section open. */
    private fun open(appKeyOnly: Boolean = false, client: (FakeHub) -> HubApi = { it }) {
        val fake = FakeHub(Scenario.Default, FakeHub.Conditions(), stepUpFresh = true)
        if (appKeyOnly) {
            runBlocking {
                fake.deletePasskey("pk_iphone")
                fake.deletePasskey("pk_mac")
            }
        }
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, client = client), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).performClick()
        compose.waitForIdle()
        tap("Diary")
        tap(text(R.string.ios_services_connect_title))
    }

    /** Frames, with the looper let go, until [label] is shown (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(label: String) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (compose.onAllNodes(offTheBar(label)).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        throw AssertionError("\"$label\" never showed up. On screen:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun tap(label: String) {
        settleUntil(label)
        val node = compose.onNode(offTheBar(label))
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun assertShown(label: String) {
        settleUntil(label)
        compose.onNode(offTheBar(label)).assertExists()
    }

    private fun assertGone(label: String) {
        val end = System.currentTimeMillis() + 5_000
        while (compose.onAllNodes(offTheBar(label)).fetchSemanticsNodes().isNotEmpty()) {
            if (System.currentTimeMillis() > end) throw AssertionError("\"$label\" is still there")
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    private fun clipboard(): String? =
        context.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

    /** What the page started, once the hub's answer and the tap were let through (at most five seconds). */
    private fun startedActivity(): Intent? {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity?.let { return it }
            Thread.sleep(20)
        }
        return null
    }

    @Test
    fun theConnectSectionHasTheTwoButtonsAndTheHint() {
        open()

        assertShown(text(R.string.connect_chatgpt))
        assertShown(text(R.string.connect_claude))
        assertShown(text(R.string.connect_hint))
    }

    @Test
    fun claudeCopiesTheAddressAndHandsTheLinkToTheSystem() {
        open()

        tap(text(R.string.connect_claude))

        val started = startedActivity()
        assertNotNull(started)
        assertEquals(Intent.ACTION_VIEW, started!!.action)
        assertEquals(
            "https://claude.ai/customize/connectors?modal=add-custom-connector&connectorName=" +
                "School%20Diary" +
                "&connectorUrl=https%3A%2F%2Fhub.example.org%2Fmcp%2Fschool",
            started.dataString,
        )
        assertEquals("https://hub.example.org/mcp/school", clipboard())
    }

    private fun copyTheAddress() {
        compose.onNodeWithContentDescription(text(R.string.common_copy)).performScrollTo().performClick()
        repeat(30) { compose.mainClock.advanceTimeByFrame() }
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals("https://hub.example.org/mcp/school", clipboard())
    }

    /** Android 13 and later show what was copied themselves. */
    @Test
    fun theSystemSaysThatTheAddressWasCopied() {
        open()
        copyTheAddress()
        compose.onNodeWithText(text(R.string.common_copied)).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid13TheAppSaysIt() {
        open()
        copyTheAddress()
        assertShown(text(R.string.common_copied))
    }

    @Test
    fun chatGPTsSheetShowsTheStepsAndTheAddressAndOpensNothing() {
        open()

        tap(text(R.string.connect_chatgpt))

        assertShown(text(R.string.connect_chatgpt_sheet_lead))
        assertShown(text(R.string.connect_chatgpt_sheet_step1))
        assertShown(text(R.string.connect_chatgpt_sheet_step2))
        assertShown(text(R.string.connect_chatgpt_sheet_step3))
        // TalkBack reads the address as it is, without the invisible marks that let it wrap.
        compose.onNode(hasContentDescription(text(R.string.connect_address)) and hasStateDescription(ADDRESS)).assertExists()
        assertNull("nothing is copied by the tap", clipboard())
        assertNull("nothing opened", shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity)

        // The Setup row of the page behind says «Done» too.
        compose.onNode(hasTextExactly(text(R.string.common_done)) and hasClickAction()).performClick()

        assertGone(text(R.string.connect_chatgpt_sheet_step1))
        // Back on the page, with its connect section open.
        assertShown(text(R.string.connect_claude))
    }

    @Test
    fun chatGPTsSheetCopiesAndSharesTheAddressAsItIs() {
        open()
        tap(text(R.string.connect_chatgpt))

        tap(text(R.string.common_copy))

        assertShown(text(R.string.common_copied))
        assertEquals(ADDRESS, clipboard())

        tap(text(R.string.connect_chatgpt_sheet_share))

        val chooser = startedActivity()!!
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        assertEquals(ADDRESS, send.getStringExtra(Intent.EXTRA_TEXT))
    }

    /** The hub is still asked about the browser's key when the person goes back: the sheet does not show up later. */
    @Test
    fun aSheetWhosePageWasLeftDoesNotOpenOnTheNextVisit() {
        val gate = CompletableDeferred<Unit>()
        var asked = 0
        open { hub ->
            object : HubApi by hub {
                override suspend fun passkeys(): List<Passkey> {
                    asked++
                    gate.await()
                    return hub.passkeys()
                }
            }
        }
        tap(text(R.string.connect_chatgpt))
        assertEquals(1, asked)
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
        gate.complete(Unit)
        compose.waitForIdle()

        tap("Diary")
        assertShown(text(R.string.ios_services_connect_title))
        assertGone(text(R.string.connect_chatgpt_sheet_title))
        assertGone(text(R.string.connect_chatgpt_sheet_step1))
    }

    @Test
    fun anAddressWrapsAfterAnySlashButTheLast() {
        val shown = breakableAddress(ADDRESS)
        assertEquals("the address itself is untouched", ADDRESS, shown.filter { it.code < 128 })
        assertEquals("https:/|/|hub.example.org/|mcp/+school", shown.replace(ZERO_WIDTH_SPACE, "|").replace(WORD_JOINER, "+"))
        assertEquals("no slash", breakableAddress("no slash"))
    }

    @Test
    fun anAppKeyOnlyPersonIsOfferedTheBrowserKeyBeforeTheAssistantOpens() {
        open(appKeyOnly = true)

        tap(text(R.string.connect_claude))

        assertShown(text(R.string.ios_services_browser_key_title))
        assertShown(text(R.string.ios_services_browser_key_text))
        assertShown(text(R.string.ios_services_browser_key_action))
        // Nothing opened yet: the assistant waits for the step.
        assertNull(shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).nextStartedActivity)

        tap(text(R.string.common_cancel))

        assertEquals(0, compose.onAllNodesWithText(text(R.string.ios_services_browser_key_title)).fetchSemanticsNodes().size)
    }

    @Test
    fun theBrowserKeyButtonOpensTheDeviceLinkInACustomTab() {
        open(appKeyOnly = true)
        tap(text(R.string.connect_claude))

        tap(text(R.string.ios_services_browser_key_action))

        val started = startedActivity()
        assertNotNull(started)
        assertEquals(true, started!!.dataString!!.startsWith("https://hub.example.org/join#t="))
        // Not app connect: the page is not told which app opened it.
        assertEquals(false, started.hasExtra(android.content.Intent.EXTRA_REFERRER))
    }

    private companion object {
        const val ADDRESS = "https://hub.example.org/mcp/school"
    }
}
