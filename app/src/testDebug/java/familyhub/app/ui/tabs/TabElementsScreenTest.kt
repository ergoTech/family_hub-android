package familyhub.app.ui.tabs

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeHub.ElementsSample
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The tab elements of family-hub v1.18.0 on screen, through the whole app on FakeHub's browser sample: the attention card,
 * the search of a section, what the app does itself for an action, the code and the steps of a page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class TabElementsScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val application: Application = ApplicationProvider.getApplicationContext()
    private lateinit var fake: FakeHub
    private lateinit var model: AppModel

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = application.getString(id, *args)

    private fun open(sample: ElementsSample) {
        fake = FakeHub(stepUpFresh = true).apply { offerTabElements(sample) }
        model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread {
            model.start()
            model.tab = AppTab.Module("school")
        }
        settleUntil(hasTestTag("row.session.state"))
    }

    private fun shown(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** Frames, with the looper let go, until [matcher] is on screen (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(matcher: SemanticsMatcher) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            if (shown(matcher)) return compose.waitForIdle()
            Thread.sleep(20)
        }
        throw AssertionError("${matcher.description} never showed:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** An action of a row, as the row's menu offers it. */
    private fun choose(row: String, action: String) {
        tap(row)
        compose.onNodeWithText(action).performClick()
        compose.waitForIdle()
    }

    private fun nextStarted(): Intent? = shadowOf(application).nextStartedActivity

    private val clipboard = application.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    // The attention card and live screens

    @Test
    fun theAttentionCardOffersTheLiveScreenOnTheHubsWebsiteAndPostsNothing() {
        open(ElementsSample.Handoff)
        compose.onNodeWithText(text(R.string.ios_tabs_attention_header)).assertExists()
        compose.onNodeWithText("Solve the captcha on shop.example.net and tap “Done”").assertExists()
        compose.onNodeWithText("Your assistant's request${Char(0xA0)}· since 12:18").assertExists()

        tap("attention.action")
        compose.onNodeWithText(text(R.string.android_live_web_title)).assertExists()
        compose.onNodeWithText(text(R.string.android_live_web_text, "hub.example.org")).assertExists()
        assertNull("nothing opens before the yes", nextStarted())
        compose.onNodeWithText(text(R.string.ios_tabs_link_open)).performClick()
        compose.waitForIdle()

        val started = nextStarted()!!
        assertEquals(Intent.ACTION_VIEW to "${fake.origin}/live/school/l-0123456789abcdef", started.action to started.dataString)
        assertTrue("nothing reached the module", fake.receivedTabActions().isEmpty())
        assertFalse(shown(hasText(text(R.string.android_live_web_title))))
    }

    @Test
    fun aLiveScreenThatAnAnswerNamesIsOfferedToo() {
        open(ElementsSample.Running)
        assertFalse(shown(hasText(text(R.string.ios_tabs_attention_header))))
        choose("row.session.state", "Open browser screen")
        settleUntil(hasText(text(R.string.android_live_web_title)))
        assertEquals(listOf(TabActionRequest("session", "state", "open")), fake.receivedTabActions())
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertNull(nextStarted())
    }

    // Copies and links

    @Test
    fun aCopiedLinkIsHiddenInTheSystemsPreviewAndTheSystemSaysCopied() {
        open(ElementsSample.Running)
        choose("row.files.f1", "Copy link")
        val clip = clipboard.primaryClip!!
        assertEquals("${fake.origin}/api/school/public/f/T0k3n/tickets-krakow.pdf", clip.getItemAt(0).text)
        assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
        assertFalse(shown(hasText(text(R.string.ios_tabs_copied))))
        assertTrue(fake.receivedTabActions().isEmpty())
    }

    @Test
    @Config(sdk = [30])
    fun beforeAndroid13TheAppSaysCopiedItself() {
        open(ElementsSample.Running)
        choose("row.files.f1", "Copy link")
        settleUntil(hasText(text(R.string.ios_tabs_copied)))
    }

    @Test
    fun theModulesOwnFileOpensAtOnce() {
        open(ElementsSample.Running)
        choose("row.files.f2", "Download")
        assertEquals("${fake.origin}/api/school/public/f/T0k3n/invoice-12-2026.pdf", nextStarted()?.dataString)
        assertFalse(shown(hasText(text(R.string.ios_tabs_link_title))))
    }

    // The search

    @Test
    fun theMagnifierOpensTheSectionsPageWithItsSearchReady() {
        open(ElementsSample.Running)
        assertFalse("sites have no search", shown(hasTestTag("sectionSearch.sites")))
        assertTrue(shown(hasTestTag("sectionSearch.files") and hasContentDescription("Search files")))
        tap("sectionSearch.files")
        settleUntil(hasTestTag("sectionPage.files"))
        val search = compose.onNodeWithTag("section.search")
        search.assertIsFocused()
        assertEquals("Search files", search.fetchSemanticsNode().config[SemanticsProperties.HintText])
        assertTrue(shown(hasTestTag("sectionPage.footer")))

        search.performTextInput("pdf")
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_tabs_search_found, 2, 7)).assertExists()
        assertFalse("in place of the footer", shown(hasTestTag("sectionPage.footer")))
        search.performTextInput("zzz")
        compose.waitForIdle()
        assertFalse(shown(hasTestTag("sectionPage.found")))
        compose.onNodeWithText(text(R.string.ios_tabs_section_search_none)).assertExists()
    }

    @Test
    fun showAllOpensTheSamePageWithNoKeyboard() {
        open(ElementsSample.Running)
        tap("showAll.files")
        settleUntil(hasTestTag("sectionPage.files"))
        compose.onNodeWithTag("section.search").assertIsNotFocused()
    }

    // The code, the steps, the keys

    @Test
    fun theVaultIsPairedWithACodeToCopyOrToScan() {
        open(ElementsSample.Empty)
        tap("row.vault.pair")
        settleUntil(hasTestTag("row.vault.pairing"))
        tap("row.vault.pairing")
        settleUntil(hasTestTag("qr.code"))
        compose.onNodeWithText("K7QX M2PA R9TD W4HE").assertExists()
        assertFalse("a phone cannot scan itself", shown(hasTestTag("qr.image")))
        compose.onNodeWithText("Copy the code.").assertExists()

        tap("qr.copy")
        assertEquals("what a scan gives", "K7QXM2PAR9TDW4HE", clipboard.primaryClip!!.getItemAt(0).text)
        tap("qr.show")
        assertTrue(shown(hasTestTag("qr.image") and hasContentDescription(text(R.string.ios_tabs_qr_label))))
        assertFalse(shown(hasTestTag("qr.show")))
    }

    @Test
    fun aRedRowAsksBeforeItResets() {
        open(ElementsSample.Running)
        val row = compose.onNodeWithTag("row.reset.reset").performScrollTo()
        assertEquals("Reset", row.fetchSemanticsNode().config[SemanticsActions.OnClick].label)
        row.performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Reset the whole browser profile? You'll be logged out of every site.").assertExists()
        assertTrue(fake.receivedTabActions().isEmpty())
    }
}
