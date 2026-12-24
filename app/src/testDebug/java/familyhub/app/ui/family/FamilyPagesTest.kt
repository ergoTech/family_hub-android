package familyhub.app.ui.family

import android.app.Application
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.InviteModel
import familyhub.app.model.RecoveryModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/**
 * F2, F3 and F4 through the whole app on a `FakeHub`: the invite and its link, a person's page, the recovery link, and
 * the one-time link that is shown once and reaches no log. Android's own cases, as the iPhone app's UI tests have no
 * Family case.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class FamilyPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private class Rig(val model: AppModel, val fake: FakeHub)

    private fun rig(
        scenario: Scenario = Scenario.Default,
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        prepare: (FakeHub) -> Unit = {},
    ): Rig {
        // A fresh step-up: the prompt is not what these cases are about.
        val fake = FakeHub(scenario, conditions, stepUpFresh = true).also(prepare)
        return Rig(AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) }), scope), fake)
    }

    private fun open(rig: Rig): AppModel {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        start(rig)
        return rig.model
    }

    private fun start(rig: Rig) {
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
    }

    private fun tap(label: String) {
        val node = compose.onNodeWithText(label)
        // A page that does not scroll has no scroll action to reach; the button is on screen already.
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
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

    private fun tapLast(label: String) {
        compose.onAllNodesWithText(label).onLast().performClick()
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

    private fun type(value: String) {
        compose.onNode(hasSetTextAction()).performTextInput(value)
        compose.waitForIdle()
    }

    // F2

    @Test
    fun anOwnerInvitesAPersonAndSharesTheLinkTheyGet() {
        val rig = rig()
        val model = open(rig)
        ShadowLog.clear()

        tap(text(R.string.account_invite))
        assertShown(text(R.string.invite_title))
        // An empty name is the web's «Fill in this field»: nothing is made.
        tap(text(R.string.invite_create))
        assertShown(text(R.string.form_required))
        assertEquals(1, runBlocking { rig.fake.account().invites.size })

        type("Carlos")
        tap(text(R.string.invite_create))
        assertShown(text(R.string.invite_ready, "Carlos"))
        compose.onNodeWithContentDescription(text(R.string.invite_qr)).assertExists()
        val url = model.active!!.kept<InviteModel>(INVITE_PAGE_KEY) { error("the page's model") }.created!!.url
        assertTrue(url.startsWith("https://hub.example.org/join#t="))
        // The link is on the page once: the row that copies it.
        compose.onAllNodesWithText(url.substringAfter("#t="), substring = true).assertCountEquals(1)

        // Copy: a sensitive clip.
        compose.onNodeWithContentDescription(text(R.string.ios_link_copy)).performClick()
        val clip = context.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals(url, clip.getItemAt(0).text.toString())
        assertTrue(clip.description.extras!!.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))

        // Share: the system's chooser for a plain text with the link.
        tap(text(R.string.invite_share))
        val chooser = shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals("text/plain", send.type)
        val sent = send.getStringExtra(Intent.EXTRA_TEXT)!!
        assertTrue(sent.contains(url))
        assertTrue(sent.contains(text(R.string.invite_share_text, "Our Family")))
        assertNotLogged(url)

        // Done: the people list shows the invite, and the link is gone from the app.
        tap(text(R.string.common_done))
        assertShown("Carlos")
        assertShown(text(R.string.account_invite))
        val fresh = model.active!!.kept(INVITE_PAGE_KEY) { InviteModel(model.active!!) }
        assertNull("the link is not kept once the page is left", fresh.created)
    }

    @Test
    fun aMemberHubRefusalStaysUnderTheNameAndNothingIsMade() {
        val rig = rig(Scenario.Default)
        open(rig)
        rig.fake.signInAs("per_bob")

        tap(text(R.string.account_invite))
        type("Carlos")
        tap(text(R.string.invite_create))

        assertShown(text(R.string.error_forbidden))
        // Read as the owner (a member does not see the invites): the seed's one, and no «Carlos».
        rig.fake.signInAs("per_alice")
        assertEquals(listOf("Grandma"), runBlocking { rig.fake.account().invites.map { it.name } })
    }

    @Test
    fun theLinkSurvivesARotationAndIsShownOnce() {
        val rig = rig()
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        start(rig)
        tap(text(R.string.account_invite))
        type("Carlos")
        tap(text(R.string.invite_create))
        val hub = rig.model.active!!
        val url = hub.kept<InviteModel>(INVITE_PAGE_KEY) { error("the page's model") }.created!!.url

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertShown(text(R.string.invite_ready, "Carlos"))
        compose.onAllNodesWithText(url.substringAfter("#t="), substring = true).assertCountEquals(1)
        assertEquals(1, runBlocking { rig.fake.account().invites.count { it.name == "Carlos" } })
    }

    @Test
    fun leavingBeforeALinkWasMadeKeepsNothing() {
        val rig = rig()
        val model = open(rig)
        tap(text(R.string.account_invite))
        type("Carlos")
        back()
        tap(text(R.string.account_invite))
        // A new page: the name is empty again.
        assertShown(text(R.string.invite_name))
        assertAbsent("Carlos")
        assertNotNull(model.active)
    }

    // F3

    @Test
    fun aPersonsPageShowsTheirRoleAndRestoreAndRemove() {
        open(rig())

        tap("Bob")

        assertShown(text(R.string.role_member), substring = true)
        assertShown(text(R.string.recovery_title))
        assertShown(text(R.string.recovery_row_footer, "Bob"))
        assertShown(text(R.string.account_member_remove))
    }

    @Test
    fun aHubThatDoesNotRestoreAccessOffersOnlyTheRemoval() {
        open(rig(conditions = FakeHub.Conditions(recoveryOff = true)))

        tap("Bob")

        assertAbsent(text(R.string.recovery_title))
        assertShown(text(R.string.account_member_remove))
    }

    @Test
    fun removingAPersonAsksFirstAndTakesThemOutOfTheFamily() {
        val rig = rig()
        open(rig)

        tap("Bob")
        tap(text(R.string.account_member_remove))
        assertShown(text(R.string.account_member_remove_confirm, "Bob"))
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertEquals(2, runBlocking { rig.fake.account().members.size })

        tap(text(R.string.account_member_remove))
        // A snackbar goes by on the idle clock: hold it.
        compose.mainClock.autoAdvance = false
        tapLast(text(R.string.account_member_remove))
        settleUntil(text(R.string.account_member_removed, "Bob"))
        // The news stays up for a while: it is not cancelled when the page that said it is consumed.
        compose.mainClock.advanceTimeBy(2_000)

        // Back on the list, which is read again, with the news.
        assertShown(text(R.string.account_member_removed, "Bob"))
        assertEquals(listOf("Alice"), runBlocking { rig.fake.account().members.map { it.name } })
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertAbsent("Bob")
    }

    @Test
    fun theLiveLinkOfAPersonIsOnTheirPageAndRevokingItSaysSo() {
        val rig = rig { it.issueRecoveryLink("per_bob", "per_alice") }
        open(rig)

        tap("Bob")
        assertShown(text(R.string.recovery_link))
        assertShown("made by Alice", substring = true)
        tap(text(R.string.account_invite_revoke))

        assertShown(text(R.string.recovery_revoked))
        assertAbsent(text(R.string.recovery_link))
        assertNull(rig.fake.liveRecoveryLink("per_bob"))
    }

    // F4

    @Test
    fun theRecoveryLinkIsMadeShownOnceAndTheListShowsItAfter() {
        val rig = rig()
        val model = open(rig)
        ShadowLog.clear()

        tap("Bob")
        tap(text(R.string.recovery_title))
        // The consequences first.
        assertShown(text(R.string.recovery_text, "Bob"))
        assertShown(text(R.string.recovery_consequence_wipe, "Bob"))
        assertShown(text(R.string.recovery_consequence_keep))
        assertShown(text(R.string.recovery_consequence_once))
        assertShown(text(R.string.recovery_consequence_log, "Bob"))
        assertShown(text(R.string.recovery_consequence_hand, "Bob"))

        tap(text(R.string.recovery_create))
        assertShown(text(R.string.recovery_ready, "Bob"))
        compose.onNodeWithContentDescription(text(R.string.recovery_qr)).assertExists()
        assertShown(text(R.string.recovery_footnote, "Bob"))
        val url = linkOf(model, "per_bob")
        compose.onAllNodesWithText(url.substringAfter("#t="), substring = true).assertCountEquals(1)
        // Never offered to the person who made it: it is for another.
        assertAbsent(text(R.string.ios_link_open_safari))

        // The logs never held it.
        assertNotLogged(url)

        tap(text(R.string.common_done))
        // Back on the root (F4 and F3 closed): Bob's row says when the link ends.
        assertShown(text(R.string.recovery_until, ""), substring = true)
        assertEquals("the link is not kept once the page is left", Unit, model.active!!.kept<Any>("recovery:per_bob") { Unit })
    }

    @Test
    fun revokingTheNewLinkClosesBothPagesAndSaysSo() {
        val rig = rig()
        open(rig)

        tap("Bob")
        tap(text(R.string.recovery_title))
        tap(text(R.string.recovery_create))
        compose.mainClock.autoAdvance = false
        tap(text(R.string.recovery_revoke))
        settleUntil(text(R.string.recovery_revoked))
        compose.mainClock.advanceTimeBy(2_000)

        assertShown(text(R.string.recovery_revoked))
        assertShown(text(R.string.account_invite))
        assertNull(rig.fake.liveRecoveryLink("per_bob"))
    }

    @Test
    fun aLiveLinkIsToldOnTheExplainerAndANewOneReplacesIt() {
        val rig = rig { it.issueRecoveryLink("per_bob", "per_alice") }
        open(rig)
        val first = rig.fake.liveRecoveryLink("per_bob")!!.id

        tap("Bob")
        tap(text(R.string.recovery_title))
        assertShown("made by Alice", substring = true)
        assertShown(text(R.string.recovery_replace))
        assertShown(text(R.string.recovery_revoke))
        tap(text(R.string.recovery_replace))

        assertShown(text(R.string.recovery_ready, "Bob"))
        assertTrue(rig.fake.liveRecoveryLink("per_bob")!!.id != first)
    }

    @Test
    fun theRecoveryRefusalHasItsWords() {
        compose.setContent { FamilyHubTheme(darkTheme = false) { androidx.compose.material3.Text(familyhub.app.ui.onboarding.errorText(familyhub.hubkit.client.HubErrorCode.RecoveryRefused)) } }
        assertShown(text(R.string.error_recovery_refused))
    }

    /** The one-time link, or the token in it, is in no log line, whatever the tag or level. */
    private fun assertNotLogged(url: String) {
        val token = url.substringAfter("#t=")
        val leaks = ShadowLog.getLogs().filter {
            it.msg.contains(token) || it.msg.contains(url) || it.throwable?.stackTraceToString()?.contains(token) == true
        }
        assertTrue("the link reached the log: ${leaks.map { it.tag }}", leaks.isEmpty())
    }

    // O10

    @Test
    fun aRestoredPersonMeetsTheNoticeOnceAndCanDisconnectTheirAssistants() {
        val rig = rig(Scenario.Member) { it.leaveRecoveryNotice("per_bob", "per_alice") }
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()

        assertShown(text(R.string.recovery_notice_title))
        assertShown(text(R.string.recovery_notice_connections))
        assertShown("Claude")
        // Their own connections only: Alice's ChatGPT and Claude are not shown.
        assertAbsent("ChatGPT")

        tap(text(R.string.recovery_notice_disconnect_all))
        assertShown(text(R.string.recovery_notice_disconnect_all_confirm))
        tapLast(text(R.string.recovery_notice_disconnect_all))
        assertShown(text(R.string.recovery_notice_disconnected))
        assertEquals(emptyList<Any>(), runBlocking { rig.fake.connections() }.filter { it.person.id == "per_bob" })

        tap(text(R.string.recovery_notice_ok))
        assertAbsent(text(R.string.recovery_notice_title))
        // Told once: the hub no longer has the notice.
        assertNull(runBlocking { rig.fake.me() }.recoveryNotice)
    }

    private fun linkOf(model: AppModel, personId: String): String =
        (model.active!!.kept<RecoveryModel>("recovery:$personId") { error("the page's model") }.phase as RecoveryModel.Phase.Link).link.url
}
