package familyhub.app.ui.services

import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
 * C4 on the service page, through the whole app on a `FakeHub`: the two Connect buttons and the hint, the address copied,
 * the link each button opens, and the browser-key step for a person who has only the app's own key. The iPhone app's UI
 * tests have no such case: these are Android's own.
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
    private fun open(appKeyOnly: Boolean = false) {
        val fake = FakeHub(Scenario.Default, FakeHub.Conditions(), stepUpFresh = true)
        if (appKeyOnly) {
            runBlocking {
                fake.deletePasskey("pk_iphone")
                fake.deletePasskey("pk_mac")
            }
        }
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).performClick()
        compose.waitForIdle()
        tap("Школьный дневник")
        tap(text(R.string.ios_services_connect_title))
    }

    /** Frames, with the looper let go, until [label] is shown (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(label: String) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
        throw AssertionError("\"$label\" never showed up. On screen:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun tap(label: String) {
        settleUntil(label)
        val node = compose.onNodeWithText(label)
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun assertShown(label: String) {
        settleUntil(label)
        compose.onNodeWithText(label).assertExists()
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
                "%D0%A8%D0%BA%D0%BE%D0%BB%D1%8C%D0%BD%D1%8B%D0%B9%20%D0%B4%D0%BD%D0%B5%D0%B2%D0%BD%D0%B8%D0%BA" +
                "&connectorUrl=https%3A%2F%2Fhub.example.org%2Fmcp%2Fschool",
            started.dataString,
        )
        assertEquals("https://hub.example.org/mcp/school", clipboard())
    }

    @Test
    fun chatGPTCopiesTheAddressSaysSoAndOpensItsPageInACustomTab() {
        open()

        tap(text(R.string.connect_chatgpt))

        val started = startedActivity()
        assertNotNull(started)
        assertEquals("https://chatgpt.com/plugins", started!!.dataString)
        assertEquals("https://hub.example.org/mcp/school", clipboard())
        assertShown(text(R.string.connect_copied, "ChatGPT"))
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
    }
}
