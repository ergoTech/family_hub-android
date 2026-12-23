package familyhub.app.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubState
import familyhub.app.theme.FamilyHubTheme
import familyhub.hubkit.auth.InMemoryAppKeyStore
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** «Try the demo» on the welcome screen: the demo runs beside the app and leaves nothing in it. */
@RunWith(RobolectricTestRunner::class)
class DemoTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    /** The app's own environment: no hub, so it shows O1. Its keys and saved hubs must stay empty. */
    private val keys = InMemoryAppKeyStore()
    private val env = FakeAppEnvironment(emptyList(), language = { "en" }, keys = keys)
    private val model = AppModel(env, scope)

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theDemoOpensItsOwnHubAndLeavingItReturnsToTheWelcome() {
        startDemo()

        val demo = model.demo
        assertNotNull(demo)
        assertEquals(HubState.Ready, demo?.active?.state)
        compose.onNodeWithText(text(R.string.demo_badge_label)).assertExists()
        // The app's own model saw none of it.
        assertNull(model.active)
        assertTrue(env.savedHubs().isEmpty())
        assertTrue(env.knownHubs().isEmpty())

        compose.onNodeWithText(text(R.string.demo_leave)).performClick()
        compose.waitForIdle()

        assertNull(model.demo)
        compose.onNodeWithText(text(R.string.demo_start)).assertExists()
    }

    @Test
    fun signingOutAndRemovingTheHubLeaveTheDemo() {
        startDemo()
        compose.runOnUiThread { model.demo?.active?.signOut() }
        compose.waitForIdle()
        assertNull(model.demo)

        startDemo()
        compose.runOnUiThread { model.demo?.let { demo -> demo.remove(demo.hubs.first()) } }
        compose.waitForIdle()
        assertNull(model.demo)
    }

    @Test
    fun addingAHubIsExplainedInTheDemo() {
        startDemo()

        compose.runOnUiThread { model.demo?.addHub() }
        compose.waitForIdle()

        assertNull(model.demo?.overlay)
        assertEquals(R.string.demo_cant_add, model.demo?.demoNote)
    }

    @Test
    @Config(qualifiers = "uk")
    fun theDemoWordsAreInTheAppsLanguage() {
        val words = demoWords(ApplicationProvider.getApplicationContext())

        assertEquals("uk", words.locale.language)
        assertEquals("Яблука", words.translate("Apples"))
        assertEquals("no such word", words.translate("no such word"))
    }

    @Test
    @Config(qualifiers = "cs")
    fun theDemoDatesFollowTheTextsNotADeviceLanguageTheAppLacks() {
        assertEquals("en", demoWords(ApplicationProvider.getApplicationContext()).locale.language)
    }

    private var shown = false

    private fun startDemo() {
        if (!shown) {
            shown = true
            compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
            compose.runOnUiThread { model.start() }
        }
        compose.onNodeWithText(text(R.string.demo_start)).performClick()
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)
}
