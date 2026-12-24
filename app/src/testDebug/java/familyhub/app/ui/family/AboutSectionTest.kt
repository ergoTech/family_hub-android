package familyhub.app.ui.family

import android.app.Application
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import familyhub.app.BuildConfig
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.FamilyModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import java.time.Instant
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast

/**
 * «About» on the Family tab: the version of this build, and the public pages, each only when the build has its address.
 * The addresses are the owner's (`gradle.properties`), so the iPhone app's `AboutLinksTests` is not ported.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class AboutSectionTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val app: Application = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int) = app.getString(id)

    private fun show(about: About) {
        val model = AppModel(FakeAppEnvironment(listOf(FakeHub()), language = { "en" }), scope)
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        val hub = model.active!!
        val family = FamilyModel(hub).also { runBlocking { it.load() } }
        compose.setContent {
            FamilyHubTheme(darkTheme = false) { FamilyScreen(hub, family, now = Instant.now(), open = {}, about = about) }
        }
        compose.waitForIdle()
    }

    private fun tap(@StringRes label: Int) {
        compose.onNodeWithText(text(label)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun aBuildWithoutThePagesShowsOnlyItsVersion() {
        show(About("0.1.0 (1)", privacyUrl = null, supportUrl = null))

        compose.onNode(hasText(text(R.string.ios_about_version)) and hasText("0.1.0 (1)")).performScrollTo().assertExists()
        compose.onNodeWithText(text(R.string.ios_about_privacy)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ios_about_support)).assertDoesNotExist()
        // The version is told, not pressed.
        compose.onNode(hasText(text(R.string.ios_about_version)) and hasClickAction()).assertDoesNotExist()
    }

    @Test
    fun thePagesOpenInTheBrowser() {
        show(About("1.0.0 (7)", "https://example.org/privacy/", "https://example.org/support/"))

        for ((label, url) in listOf(
            R.string.ios_about_privacy to "https://example.org/privacy/",
            R.string.ios_about_support to "https://example.org/support/",
        )) {
            tap(label)
            val started = shadowOf(app).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, started.action)
            assertEquals(url, started.dataString)
        }
        assertNull(ShadowToast.getLatestToast())
    }

    @Test
    fun aDeviceWithoutABrowserSaysSo() {
        shadowOf(app).checkActivities(true)
        show(About("1.0.0 (7)", "https://example.org/privacy/", null))

        tap(R.string.ios_about_privacy)

        assertEquals(text(R.string.android_no_browser), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun theBuildsOwnWordsAreItsVersionAndHttpsPages() {
        assertEquals("${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", About.app.version)
        for (url in listOfNotNull(About.app.privacyUrl, About.app.supportUrl)) assertTrue(url, url.startsWith("https://"))
    }
}
