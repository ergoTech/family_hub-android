package familyhub.app.ui.family

import android.app.Application
import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.DeviceLinkModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.models.Passkey
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import java.time.Duration
import java.time.Instant

/**
 * F5 to F7 through the whole app on a `FakeHub`: the passkeys, one passkey's page, and «Connect a device». Android's own
 * cases, as the iPhone app's UI tests have no Family case.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class PasskeysPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private class Rig(val model: AppModel, val fake: FakeHub, val env: FakeAppEnvironment)

    private fun rig(scenario: Scenario = Scenario.Default, now: () -> Instant = Instant::now): Rig {
        // A fresh step-up: the prompt is not what these cases are about.
        val fake = FakeHub(scenario, stepUpFresh = true, now = now)
        val env = FakeAppEnvironment(listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) })
        return Rig(AppModel(env, scope), fake, env)
    }

    /** The app on the Family tab, then the «Passkeys» row. */
    private fun open(rig: Rig) {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        start(rig)
    }

    private fun start(rig: Rig) {
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        tap(text(R.string.passkeys_title))
    }

    private fun tap(label: String) {
        val node = compose.onNodeWithText(label)
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun assertShown(label: String, substring: Boolean = false) {
        compose.onNodeWithText(label, substring = substring).assertExists()
    }

    private fun assertAbsent(label: String, substring: Boolean = false) {
        compose.onNodeWithText(label, substring = substring).assertDoesNotExist()
    }

    private fun back() {
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
    }

    /** Frames, with the clock held so a snackbar stays up, until [label] is shown (at most five seconds). */
    private fun settleUntil(label: String) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()) return
            Thread.sleep(20)
        }
    }

    /** The one-time link, or the token in it, is in no log line, whatever the tag or level. */
    private fun assertNotLogged(url: String) {
        val token = url.substringAfter("#t=")
        val leaks = ShadowLog.getLogs().filter {
            it.msg.contains(token) || it.msg.contains(url) || it.throwable?.stackTraceToString()?.contains(token) == true
        }
        assertTrue("the link reached the log: ${leaks.map { it.tag }}", leaks.isEmpty())
    }

    private fun passkeys(rig: Rig): List<Passkey> = runBlocking { rig.fake.passkeys() }

    @Test
    fun theGlyphIsTheKeyForTheAppsOwnAndAPhoneForAPhonesName() {
        val now = Instant.now()
        val app = Passkey("a", "Family Hub AI", now, app = "Family Hub AI")
        val phone = Passkey("b", "Bella's iPhone", now)
        val pixel = Passkey("c", "Pixel 9", now)
        val mac = Passkey("d", "MacBook Pro", now)
        val claiming = Passkey("e", "Bella's iPhone", now, app = "Family Hub AI")
        assertEquals(PasskeyGlyph.Key, passkeyGlyph(app))
        assertEquals(PasskeyGlyph.Phone, passkeyGlyph(phone))
        assertEquals(PasskeyGlyph.Phone, passkeyGlyph(pixel))
        assertEquals(PasskeyGlyph.Key, passkeyGlyph(mac))
        // A passkey that only claims to be the app's is a hint, not proof: the generic key, not a phone either.
        assertEquals(PasskeyGlyph.Key, passkeyGlyph(claiming))
    }

    @Test
    fun listsTheKeysWithTheirMetaAndOffersTheDeviceLink() {
        val rig = rig()
        open(rig)
        assertShown("iPhone")
        assertShown("MacBook Pro")
        assertShown(text(R.string.passkeys_add))
        assertShown(text(R.string.device_link_title))
        assertShown(text(R.string.device_link_footer))
        // The app's own key is named as the app is: its name and the meta, not the app's name twice.
        compose.onAllNodesWithText("Family Hub AI").assertCountEquals(1)
        assertAbsent(text(R.string.device_link_pending))
    }

    @Test
    fun addingAKeyOnAPhoneThatHoldsNoneListsItAndSaysSo() {
        val rig = rig()
        open(rig)
        val before = passkeys(rig).size
        tap(text(R.string.passkeys_add))
        settleUntil(text(R.string.passkeys_added))
        assertShown(text(R.string.passkeys_added))
        assertEquals(before + 1, passkeys(rig).size)
        // The device holds the new key, kept.
        val kept = AppAuthenticator.allKeys(rig.env.keys)
        assertEquals(1, kept.size)
        assertTrue(!kept.single().isPending)
        compose.onAllNodesWithText("Passkey ${before + 1}", substring = true).assertCountEquals(1)
    }

    @Test
    fun aPhoneThatHoldsAKeyAlreadyIsToldSo() {
        val rig = rig()
        open(rig)
        tap(text(R.string.passkeys_add))
        assertShown(text(R.string.passkeys_add))
        // Once more, now that it holds a key: the hub lists it as excluded.
        tap(text(R.string.passkeys_add))
        assertShown(text(R.string.passkeys_exists))
        tap(text(R.string.common_ok))
        assertAbsent(text(R.string.passkeys_exists))
    }

    @Test
    fun renamingAKeyClosesItsPageAndSaysSaved() {
        val rig = rig()
        open(rig)
        tap("MacBook Pro")
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("Kitchen Mac")
        tap(text(R.string.common_save))
        settleUntil(text(R.string.common_saved))
        assertShown(text(R.string.common_saved))
        assertShown("Kitchen Mac")
        assertAbsent("MacBook Pro")
        assertEquals("Kitchen Mac", passkeys(rig)[1].name)
    }

    @Test
    fun anUnchangedOrEmptyNameCannotBeSaved() {
        val rig = rig()
        open(rig)
        tap("MacBook Pro")
        compose.onNodeWithText(text(R.string.common_save)).assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNodeWithText(text(R.string.common_save)).assertIsNotEnabled()
    }

    @Test
    fun removingAKeyAsksFirstThenLeavesThePageAndSaysSo() {
        val rig = rig()
        open(rig)
        tap("MacBook Pro")
        tap(text(R.string.common_delete))
        assertShown(text(R.string.passkeys_remove_confirm, "MacBook Pro"))
        assertShown(text(R.string.passkeys_remove_text))
        // Asked, not done.
        assertEquals(3, passkeys(rig).size)
        compose.onAllNodesWithText(text(R.string.common_delete)).onLast().performClick()
        compose.waitForIdle()
        settleUntil(text(R.string.passkeys_removed))
        assertShown(text(R.string.passkeys_removed))
        assertAbsent("MacBook Pro")
        assertEquals(listOf("iPhone", "Family Hub AI"), passkeys(rig).map { it.name })
    }

    @Test
    fun theAppsOwnKeyAsksWithTheWordsForThisPhone() {
        val rig = rig()
        open(rig)
        tap("Family Hub AI")
        tap(text(R.string.common_delete))
        assertShown(text(R.string.ios_passkey_remove_app))
    }

    @Test
    fun theOnlyKeyHasNoDeleteAndSaysWhy() {
        val rig = rig(Scenario.Member)
        open(rig)
        tap("iPhone")
        assertShown(text(R.string.passkeys_last))
        tap(text(R.string.common_delete))
        assertAbsent(text(R.string.passkeys_remove_confirm, "iPhone"))
        assertEquals(1, passkeys(rig).size)
    }

    @Test
    fun theDeviceLinkShowsItsQrCodeCopiesAndSharesAndIsListedUntilRevoked() {
        val rig = rig()
        open(rig)
        ShadowLog.clear()
        tap(text(R.string.device_link_title))
        assertShown(text(R.string.device_link_text))
        compose.onNodeWithContentDescription(text(R.string.device_link_qr)).assertExists()
        assertShown(text(R.string.device_link_footnote, "Алиса"))
        val link = runBlocking { rig.fake.deviceLinks() }.single()

        // The link is on the page once: the row that copies it.
        val url = rig.model.active!!.kept<DeviceLinkModel>(DEVICE_LINK_PAGE_KEY) { error("the page's model") }
            .let { (it.phase as DeviceLinkModel.Phase.Link).link.url }
        compose.onAllNodesWithText(url.substringAfter("#t="), substring = true).assertCountEquals(1)
        compose.onNodeWithContentDescription(text(R.string.ios_link_copy)).performClick()
        val clip: ClipData = context.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!
        assertEquals(url, clip.getItemAt(0).text.toString())
        tap(text(R.string.invite_share))
        val chooser = shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val sent = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(sent.contains(url))
        assertTrue(sent.contains(text(R.string.device_link_share_text)))
        assertNotLogged(url)

        // Done: F5 lists the link that waits, and revoking it says so.
        tap(text(R.string.common_done))
        assertShown(text(R.string.device_link_pending))
        assertShown(text(R.string.device_link_row))
        compose.onAllNodesWithText(text(R.string.account_invite_revoke)).onFirst().performClick()
        compose.waitForIdle()
        settleUntil(text(R.string.device_link_revoked))
        assertShown(text(R.string.device_link_revoked))
        assertAbsent(text(R.string.device_link_pending))
        assertTrue(runBlocking { rig.fake.deviceLinks() }.none { it.id == link.id })
    }

    @Test
    fun aSixthLinkSaysFiveWaitAlreadyAndOffersNoRetry() {
        val rig = rig()
        repeat(5) { runBlocking { rig.fake.createDeviceLink() } }
        open(rig)
        tap(text(R.string.device_link_title))
        assertShown(text(R.string.device_link_limit))
        assertAbsent(text(R.string.offline_retry))
        assertEquals(5, runBlocking { rig.fake.deviceLinks() }.size)
    }

    @Test
    fun anExpiredLinkOffersANewOne() {
        // The hub's clock is three days behind the phone's: the link it makes has ended already, for the phone.
        val rig = rig(now = { Instant.now().minus(Duration.ofDays(3)) })
        open(rig)
        tap(text(R.string.device_link_title))
        assertShown(text(R.string.link_expired))
        assertShown(text(R.string.device_link_new))
        tap(text(R.string.device_link_new))
        assertEquals(2, runBlocking { rig.fake.deviceLinks() }.size)
    }

    @Test
    fun aCancelledStepUpClosesTheDeviceLinkPage() {
        val rig = rig()
        rig.fake.expireStepUp()
        rig.env.verifier.failure = familyhub.hubkit.auth.PasskeyError.CANCELLED
        open(rig)
        tap(text(R.string.device_link_title))
        // Back on F5: the page left on its own, and nothing was made.
        assertShown(text(R.string.device_link_title))
        assertAbsent(text(R.string.device_link_making))
        assertTrue(runBlocking { rig.fake.deviceLinks() }.isEmpty())
    }

    @Test
    fun theLinkSurvivesARotationAndIsMadeOnce() {
        val rig = rig()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        start(rig)
        tap(text(R.string.device_link_title))
        val url = rig.model.active!!.kept<DeviceLinkModel>(DEVICE_LINK_PAGE_KEY) { error("the page's model") }
            .let { (it.phase as DeviceLinkModel.Phase.Link).link.url }

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onAllNodesWithText(url.substringAfter("#t="), substring = true).assertCountEquals(1)
        assertEquals(1, runBlocking { rig.fake.deviceLinks() }.size)
    }

    @Test
    fun theKeyPageRestoredWithNothingKeptReadsTheListAgain() {
        val rig = rig()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        start(rig)
        tap("MacBook Pro")
        // As after the death of the process: the page is restored, the list is not.
        rig.model.active!!.forget(PASSKEYS_PAGE_KEY)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertShown(text(R.string.passkeys_name))
        compose.onAllNodesWithText("MacBook Pro").assertCountEquals(2)
    }

    @Test
    fun theKeyPageSurvivesARotation() {
        val rig = rig()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        start(rig)
        tap("MacBook Pro")

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertShown(text(R.string.passkeys_name))
        // The title and the name's field.
        compose.onAllNodesWithText("MacBook Pro").assertCountEquals(2)
    }
}
