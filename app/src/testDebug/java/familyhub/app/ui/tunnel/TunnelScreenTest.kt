package familyhub.app.ui.tunnel

import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.TunnelModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeTunnelSample
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.models.TunnelLimits
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelState
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CompletableDeferred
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
import org.robolectric.shadows.ShadowLog

/**
 * The tunnel's pages through the whole app on a `FakeHub`: the cases of `fh:ios/FamilyHubUITests/TunnelUITests.swift`
 * (family-hub v1.23.0), who sees the entry rows, the two ways to a profile, and where the profile's text must not be.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h2400dp-xhdpi")
class TunnelScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val camera = FeedCamera()
    private lateinit var fake: FakeHub
    private lateinit var model: AppModel

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun plural(id: Int, n: Int): String = context.resources.getQuantityString(id, n, n)

    private fun node(tag: String) = compose.onNodeWithTag(tag)

    private fun secure() = compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    /** The app open on [tab], on a hub with these tunnels. */
    private fun show(
        tab: AppTab,
        vararg samples: FakeTunnelSample,
        scenario: Scenario = Scenario.Default,
        client: (FakeHub) -> HubApi = { it },
    ) {
        fake = FakeHub(scenario, stepUpFresh = true)
        samples.forEach(fake::offerTunnel)
        val env = FakeAppEnvironment(
            listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) }, client = client,
        )
        model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model, camera) } }
        compose.runOnUiThread { model.start() }
        compose.settleUntil("the tabs") { model.active?.moduleTabs != null }
        compose.runOnUiThread { model.tab = tab }
        compose.waitForIdle()
    }

    /** The page of [sample] open from its entry row. */
    private fun open(sample: FakeTunnelSample) {
        val family = sample.scope == TunnelScope.Family
        show(if (family) AppTab.Family else AppTab.Admin, sample)
        val entry = "tunnel.entry.${sample.scope.wire}"
        compose.settleUntil("the entry row") { compose.shows(entry) }
        node(entry).performScrollTo().performClick()
        compose.settleUntil("the page") { compose.showsText(text(if (family) R.string.tunnel_family_title else R.string.tunnel_hub_title)) && !compose.shows(entry) }
    }

    // Who sees the entry rows

    @Test
    fun theFamilyRowOpensTheWorkingCard() {
        show(AppTab.Family, FakeTunnelSample.Up)
        compose.settleUntil("the entry row") { compose.shows("tunnel.entry.family") }
        node("tunnel.entry.family").assertTextContains(text(R.string.tunnel_family_title)).assertTextContains(text(R.string.tunnel_entry_up))
        node("tunnel.entry.family").performScrollTo().performClick()
        compose.settleUntil("the card") { compose.shows("tunnel.check") }
        node("tunnel.status").assertTextContains(text(R.string.tunnel_up))
        assertTrue(compose.showsText("Alice") && compose.showsText("Bob"))
        node("tunnel.module.browser").assertIsOn()
        node("tunnel.killswitch").performScrollTo().assertIsOff()
        assertFalse("no general home network", compose.showsText(text(R.string.tunnel_lan)))
    }

    /** An older hub answers 404: the tabs are there, the rows are not. */
    @Test
    fun aHubWithoutTunnelsHasNoRows() {
        show(AppTab.Family)
        compose.settleUntil("the family") { compose.showsText(text(R.string.passkeys_title)) }
        val hub = model.active!!
        compose.settleUntil("the answer") { TunnelModel.of(hub, TunnelScope.Family).unsupported }
        assertFalse(compose.shows("tunnel.entry.family"))
        compose.runOnUiThread { model.tab = AppTab.Admin }
        compose.settleUntil("the answer") { TunnelModel.of(hub, TunnelScope.Hub).unsupported }
        assertTrue(compose.showsText(text(R.string.audit_admin_title)))
        assertFalse(compose.shows("tunnel.entry.hub"))
    }

    /** The hub gives a family's tunnel to its owner only: the member's app does not even ask. */
    @Test
    fun aMemberHasNoRowAndTheAppDoesNotAsk() {
        var asked = 0
        show(AppTab.Family, FakeTunnelSample.Up, scenario = Scenario.Member, client = { hub ->
            object : HubApi by hub {
                override suspend fun tunnel(scope: TunnelScope): TunnelState = hub.tunnel(scope).also { asked++ }
            }
        })
        compose.settleUntil("the family") { compose.showsText(text(R.string.passkeys_title)) }
        assertFalse(compose.shows("tunnel.entry.family"))
        assertEquals(0, asked)
    }

    @Test
    fun aServerWithoutTunnelsSaysSo() {
        open(FakeTunnelSample.Unavailable)
        compose.settleUntil("the card") { compose.shows("tunnel.unavailable") }
        compose.onNodeWithText(text(R.string.tunnel_unavailable_title)).assertExists()
        assertFalse(compose.shows("tunnel.upload"))
        assertFalse(compose.shows("tunnel.check"))
    }

    // The modules

    @Test
    fun aModulesHomeNetworkOpensWithTheStepUpAndShowsInItsRow() {
        open(FakeTunnelSample.Up)
        val lan = text(R.string.tunnel_summary_lan)
        assertFalse(compose.showsText(lan, substring = true))
        node("tunnel.more.browser").assertContentDescriptionEquals(text(R.string.tunnel_more_label, "Browser")).performClick()
        compose.settleUntil("its page") { compose.shows("tunnel.override.lan") }
        node("tunnel.override.lan").assertIsOff().performClick()
        compose.settleUntil("open") { fake.tunnelState(TunnelScope.Family)!!.modules.first().lan }
        node("tunnel.override.lan").assertIsOn()
        back()
        compose.settleUntil("the row's summary") { compose.showsText(lan, substring = true) }
        assertTrue("the home network ended no session", compose.showsText("Alice"))
    }

    @Test
    fun aKillSwitchChangeWithSessionsAsksFirst() {
        open(FakeTunnelSample.Up)
        node("tunnel.more.browser").performClick()
        compose.settleUntil("its page") { compose.shows("tunnel.override.direct") }
        node("tunnel.override.default").assertIsSelected()
        node("tunnel.override.direct").performClick()
        compose.settleUntil("the question") { compose.showsText(plural(R.plurals.tunnel_confirm_end_title, 2)) }
        assertEquals(emptyList<String>(), fake.tunnelWrites())
        node("tunnel.confirm").performClick()
        compose.settleUntil("the hub's answer") { fake.tunnelWrites().isNotEmpty() }
        node("tunnel.override.direct").assertIsSelected()
        assertEquals(listOf("module browser on=true kill_switch=false lan=false"), fake.tunnelWrites())
    }

    @Test
    fun untickingAModuleWithSessionsAsksFirst() {
        open(FakeTunnelSample.Up)
        node("tunnel.module.browser").assertIsOn().performClick()
        compose.settleUntil("the question") { compose.showsText(plural(R.plurals.tunnel_confirm_end_title, 2)) }
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        node("tunnel.module.browser").assertIsOn()
        assertTrue(compose.showsText("Alice"))
        node("tunnel.module.browser").performClick()
        compose.settleUntil("the question") { compose.shows("tunnel.confirm") }
        node("tunnel.confirm").performClick()
        compose.settleUntil("off") { fake.tunnelWrites().isNotEmpty() }
        node("tunnel.module.browser").assertIsOff()
        assertFalse(compose.showsText("Alice"))
    }

    /** Another device unticked the module while the question was up: «End» must not tick it on again. */
    @Test
    fun aQuestionAnsweredLateDoesNotTurnTheModuleTheOtherWay() {
        open(FakeTunnelSample.Up)
        node("tunnel.module.browser").performClick()
        compose.settleUntil("the question") { compose.shows("tunnel.confirm") }
        fake.changeTunnel(TunnelScope.Family) { s -> s.copy(modules = s.modules.map { it.copy(on = false) }) }
        val card = TunnelModel.of(model.active!!, TunnelScope.Family)
        compose.runOnUiThread { model.active!!.launch { card.load() } }
        compose.settleUntil("the news") { card.state!!.modules.none { it.on } }
        node("tunnel.confirm").performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), fake.tunnelWrites())
        node("tunnel.module.browser").assertIsOff()
    }

    /** The sessions ended while the question was up: it goes, with nothing sent, and the next tap needs none. */
    @Test
    fun aQuestionWithNoSessionsLeftGoesAway() {
        open(FakeTunnelSample.Up)
        node("tunnel.module.browser").performClick()
        compose.settleUntil("the question") { compose.shows("tunnel.confirm") }
        fake.changeTunnel(TunnelScope.Family) { s -> s.copy(modules = s.modules.map { it.copy(sessions = emptyList()) }) }
        val card = TunnelModel.of(model.active!!, TunnelScope.Family)
        compose.runOnUiThread { model.active!!.launch { card.load() } }
        compose.settleUntil("no question") { !compose.shows("tunnel.confirm") }
        assertEquals(emptyList<String>(), fake.tunnelWrites())
        node("tunnel.module.browser").assertIsOn().performClick()
        compose.settleUntil("off") { fake.tunnelWrites().isNotEmpty() }
        node("tunnel.module.browser").assertIsOff()
    }

    // The hub's

    @Test
    fun theHubTunnelShowsItsWarningsModulesAndBrokenFamilies() {
        open(FakeTunnelSample.Hub)
        compose.settleUntil("the footnote") { compose.shows("tunnel.footnote") }
        val footnote = words("tunnel.footnote")
        assertTrue(footnote, footnote.contains(plural(R.plurals.tunnel_hub_warn_modules, 1)))
        assertTrue(footnote, footnote.contains(plural(R.plurals.tunnel_hub_warn_families, 1)))
        assertTrue("the deployer's words under the route", compose.showsText("route_refused", substring = true))
        node("tunnel.module.vault").assertIsOff()
        assertTrue("an off module keeps its own home network", compose.showsText(text(R.string.tunnel_summary_lan), substring = true))
        node("tunnel.broken.acc_7q2mxk").performScrollTo().performClick()
        compose.settleUntil("removed") { fake.tunnelWrites() == listOf("broken acc_7q2mxk") }
        assertFalse(compose.shows("tunnel.broken.acc_7q2mxk"))
    }

    @Test
    fun theHubNamesModulesByTitleAndATickOnAsksFirst() {
        open(FakeTunnelSample.Hub)
        node("tunnel.module.school").assertContentDescriptionEquals("School diary")
        compose.onNode(hasText("School diary") and hasClickAction()).assertExists()
        node("tunnel.module.reminders").assertIsOff().performClick()
        compose.settleUntil("the question") { compose.showsText(plural(R.plurals.tunnel_confirm_end_title, 2)) }
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        node("tunnel.module.reminders").assertIsOff()
        node("tunnel.module.notes").performClick()
        compose.settleUntil("on, with no question") { fake.tunnelWrites().isNotEmpty() }
        node("tunnel.module.notes").assertIsOn()
    }

    /** A row kept from before its module went: it can be turned off, not on. */
    @Test
    fun aModuleThatMayNotBeRoutedCannotBeTickedOn() {
        open(FakeTunnelSample.Hub)
        fake.changeTunnel(TunnelScope.Hub) { s -> s.copy(modules = s.modules.map { if (it.id == "notes") it.copy(eligible = false) else it }) }
        compose.runOnUiThread { model.active!!.launch { TunnelModel.of(model.active!!, TunnelScope.Hub).load() } }
        compose.settleUntil("the news") { TunnelModel.of(model.active!!, TunnelScope.Hub).state!!.modules.any { !it.eligible } }
        node("tunnel.module.notes").assertIsNotEnabled()
    }

    // The profile

    @Test
    fun theProfilePageSaysTheFactsAndRemovesAfterAQuestionThatNamesTheSessions() {
        open(FakeTunnelSample.Up)
        node("tunnel.profile").performClick()
        compose.settleUntil("the page") { compose.shows("tunnel.remove") }
        listOf("vpn.example.net:51820", "10.66.0.2", "xTIBA5rb", text(R.string.tunnel_fact_yes)).forEach {
            assertTrue(it, compose.showsText(it))
        }
        assertTrue(compose.showsText(text(R.string.tunnel_warn_conf_ipv6_dropped)))
        node("tunnel.remove").performScrollTo().performClick()
        compose.settleUntil("the question") { compose.showsText(text(R.string.tunnel_remove_title)) }
        assertTrue(compose.showsText("Alice and Bob", substring = true))
        node("tunnel.confirm").performClick()
        compose.settleUntil("back on the empty card") { compose.shows("tunnel.upload") }
        assertEquals(listOf("remove"), fake.tunnelWrites())
    }

    @Test
    fun everyEventHasItsPage() {
        open(FakeTunnelSample.Up)
        node("tunnel.events.all").performScrollTo().assertTextContains(text(R.string.tunnel_events_all, 5)).performClick()
        compose.settleUntil("the page") { compose.showsText(text(R.string.tunnel_events_title)) }
        assertEquals(1, compose.onAllNodes(hasText(text(R.string.tunnel_event_profile))).fetchSemanticsNodes().size)
        assertEquals(2, compose.onAllNodes(hasText(text(R.string.tunnel_event_restored))).fetchSemanticsNodes().size)
    }

    // The upload

    /** [asks]: the camera is not allowed yet, so the system's question is up and nothing under it. */
    private fun openScanner(asks: Boolean = false) {
        node("tunnel.upload").performClick()
        compose.settleUntil("the menu") { compose.shows("tunnel.upload.scan") }
        assertTrue(compose.shows("tunnel.upload.file"))
        node("tunnel.upload.scan").performClick()
        compose.settleUntil("the scanner") {
            if (asks) shadowOf(compose.activity).lastRequestedPermission != null else compose.shows("tunnel.scan.file")
        }
    }

    private fun scan(code: String) {
        shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
        openScanner()
        compose.runOnUiThread { checkNotNull(camera.feed)(code) }
        compose.waitForIdle()
    }

    @Test
    fun aRefusedScanListsItsProblems() {
        open(FakeTunnelSample.Empty)
        scan(FakeHub.BAD_TUNNEL_CONF)
        compose.settleUntil("the problems") { compose.shows("tunnel.problems") }
        val problems = words("tunnel.problems")
        assertTrue(problems, listOf(3, 6, 11).all { problems.contains("Line $it") })
        node("tunnel.upload").assertTextContains(text(R.string.tunnel_upload_another))
        assertFalse("reasons only: no notes", compose.shows("tunnel.problems.notes"))
    }

    /** The hub lists its warnings among the refusals: a line that is fine must not read as one that breaks a rule. */
    @Test
    fun aRefusalsNoteStandsApartFromItsReason() {
        open(FakeTunnelSample.Empty)
        scan(NARROW_TUNNEL_CONF)
        compose.settleUntil("the problems") { compose.shows("tunnel.problems") }
        val reason = text(R.string.tunnel_problems_line, 10, text(R.string.tunnel_code_conf_not_full_tunnel))
        val note = text(R.string.tunnel_problems_line, 4, text(R.string.tunnel_warn_conf_dns_ignored))
        // Two nodes, so TalkBack reads each with its own title.
        assertEquals("${text(R.string.tunnel_problems_title)} $reason", words("tunnel.problems"))
        assertEquals("${text(R.string.tunnel_profile_notes)} $note", words("tunnel.problems.notes"))
        val box = node("tunnel.problems").fetchSemanticsNode().boundsInRoot
        assertTrue("the reasons come first", node("tunnel.problems.notes").fetchSemanticsNode().boundsInRoot.top >= box.bottom)
    }

    @Test
    fun aScannedProfileConnectsAndComesUp() {
        open(FakeTunnelSample.Empty)
        scan(FakeHub.GOOD_TUNNEL_CONF)
        compose.settleUntil("taken") { compose.shows("tunnel.status") }
        node("tunnel.status").assertTextContains(text(R.string.tunnel_connecting))
        val card = TunnelModel.of(model.active!!, TunnelScope.Family)
        compose.settleUntil("up") { card.state!!.phase == TunnelPhase.Up }
        node("tunnel.status").assertTextContains(text(R.string.tunnel_up))
        assertTrue(compose.showsText("vpn.example.net"))
        assertFalse(compose.shows("tunnel.problems"))
    }

    /** The camera sees the code in every frame: it is one upload. */
    @Test
    fun aCodeSeenAgainIsNotSentTwice() {
        open(FakeTunnelSample.Empty)
        shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
        openScanner()
        compose.runOnUiThread { repeat(3) { camera.feed!!(FakeHub.GOOD_TUNNEL_CONF) } }
        compose.settleUntil("taken") { compose.shows("tunnel.status") }
        assertEquals(listOf("profile"), fake.tunnelWrites())
    }

    @Test
    fun withoutTheCameraTheScannerStillOffersAFile() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.CAMERA)
        open(FakeTunnelSample.Empty)
        openScanner(asks = true)
        val answer = shadowOf(compose.activity).lastRequestedPermission
        assertEquals(listOf(Manifest.permission.CAMERA), answer.requestedPermissions.toList())
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(answer.requestCode, answer.requestedPermissions, intArrayOf(-1))
        }
        compose.settleUntil("the reason") { compose.showsText(text(R.string.ios_scan_camera_denied_title)) }
        node("tunnel.scan.file").assertExists()
        assertTrue(compose.showsText(text(R.string.ios_scan_open_settings)) || compose.showsText(text(R.string.android_scan_allow_camera)))
    }

    /** The system's picker answers with a document of [bytes]. */
    private fun pick(bytes: ByteArray) {
        node("tunnel.upload").performClick()
        compose.settleUntil("the menu") { compose.shows("tunnel.upload.file") }
        node("tunnel.upload.file").performClick()
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivityForResult
        assertEquals("the system's own picker", Intent.ACTION_OPEN_DOCUMENT, started.intent.action)
        assertEquals("no lasting access is asked for", 0, started.intent.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        val uri = Uri.parse("content://documents.example/router.conf")
        shadowOf(context.contentResolver).registerInputStream(uri, ByteArrayInputStream(bytes))
        compose.runOnUiThread { shadowOf(compose.activity).receiveResult(started.intent, Activity.RESULT_OK, Intent().setData(uri)) }
        compose.waitForIdle()
    }

    @Test
    fun aChosenFileIsSentToTheHub() {
        open(FakeTunnelSample.Empty)
        pick(FakeHub.GOOD_TUNNEL_CONF.encodeToByteArray())
        compose.settleUntil("taken") { compose.shows("tunnel.status") }
        assertEquals(listOf("profile"), fake.tunnelWrites())
        assertTrue("no document stays open to the app", context.contentResolver.persistedUriPermissions.isEmpty())
    }

    @Test
    fun aFileTooLargeOrNoTextIsSaidAndNotSent() {
        open(FakeTunnelSample.Empty)
        pick(ByteArray(TunnelLimits.MAX_PROFILE_BYTES + 1) { 'a'.code.toByte() })
        compose.settleUntil("the problem") { compose.shows("tunnel.problems") }
        assertEquals(listOf(TunnelProblem(TunnelProblem.PARSE)), TunnelModel.of(model.active!!, TunnelScope.Family).problems)

        pick(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x00))
        compose.settleUntil("the message") { compose.showsText(text(R.string.tunnel_file_unreadable)) }
        compose.onNodeWithText(text(R.string.common_ok)).performClick()
        compose.waitForIdle()
        assertFalse(compose.showsText(text(R.string.tunnel_file_unreadable)))
        assertEquals(emptyList<String>(), fake.tunnelWrites())
    }

    /** What the hub said of the last upload is gone on the next visit; the entry row's model is the same one. */
    @Test
    fun leavingThePageForgetsTheRefusedUpload() {
        open(FakeTunnelSample.Empty)
        scan(FakeHub.BAD_TUNNEL_CONF)
        compose.settleUntil("the problems") { compose.shows("tunnel.problems") }
        back()
        compose.settleUntil("the family") { compose.shows("tunnel.entry.family") }
        node("tunnel.entry.family").performScrollTo().performClick()
        compose.settleUntil("the card") { compose.shows("tunnel.upload") }
        assertFalse(compose.shows("tunnel.problems"))
    }

    // Where the profile must not be

    /** The scanner's picture has the key in it: no screenshot and no thumbnail in the list of recent apps. */
    @Test
    fun theWindowIsSecureOnlyWhileTheScannerIsOpen() {
        open(FakeTunnelSample.Empty)
        assertFalse(secure())
        shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
        openScanner()
        assertTrue(secure())
        back()
        compose.settleUntil("the card") { compose.shows("tunnel.upload") }
        assertFalse(secure())
    }

    /** A profile the hub refused, off the camera: in no log, not on the clipboard, in no saved state. */
    @Test
    fun aRefusedProfileIsInNoLogClipboardOrSavedState() {
        ShadowLog.clear()
        open(FakeTunnelSample.Empty)
        scan(FakeHub.BAD_TUNNEL_CONF)
        compose.settleUntil("the problems") { compose.shows("tunnel.problems") }
        assertTheProfileIsNowhere()
    }

    /** The same for one it took, out of a file. */
    @Test
    fun aTakenProfileIsInNoLogClipboardOrSavedState() {
        ShadowLog.clear()
        open(FakeTunnelSample.Empty)
        pick(FakeHub.GOOD_TUNNEL_CONF.encodeToByteArray())
        compose.settleUntil("taken") { compose.shows("tunnel.status") }
        assertTheProfileIsNowhere()
    }

    /** «Upload another profile» does nothing while one is on its way, and says so. */
    @Test
    fun theSecondUploadsButtonIsDisabledWhileOneIsOnItsWay() {
        val gate = CompletableDeferred<Unit>()
        var uploads = 0
        show(AppTab.Family, FakeTunnelSample.Empty, client = { hub ->
            object : HubApi by hub {
                override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState {
                    if (uploads++ > 0) gate.await()
                    return hub.uploadTunnelProfile(scope, conf)
                }
            }
        })
        compose.settleUntil("the entry row") { compose.shows("tunnel.entry.family") }
        node("tunnel.entry.family").performScrollTo().performClick()
        compose.settleUntil("the card") { compose.shows("tunnel.upload") }
        val card = TunnelModel.of(model.active!!, TunnelScope.Family)
        compose.runOnUiThread { card.upload(FakeHub.BAD_TUNNEL_CONF) }
        compose.settleUntil("the problems") { compose.shows("tunnel.problems") }
        node("tunnel.upload").assertIsEnabled()
        compose.runOnUiThread { card.upload(FakeHub.BAD_TUNNEL_CONF) }
        compose.settleUntil("on its way") { card.uploading }
        node("tunnel.upload").assertIsNotEnabled()
        gate.complete(Unit)
        compose.settleUntil("answered") { !card.uploading }
        node("tunnel.upload").assertIsEnabled()
    }

    /** On its way to the hub, while the app holds the text: the state saved then has none of it. */
    @Test
    fun aProfileOnItsWayIsNotSaved() {
        val gate = CompletableDeferred<Unit>()
        show(AppTab.Family, FakeTunnelSample.Empty, client = { hub ->
            object : HubApi by hub {
                override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState {
                    gate.await()
                    return hub.uploadTunnelProfile(scope, conf)
                }
            }
        })
        compose.settleUntil("the entry row") { compose.shows("tunnel.entry.family") }
        node("tunnel.entry.family").performScrollTo().performClick()
        compose.settleUntil("the card") { compose.shows("tunnel.upload") }
        scan(FakeHub.GOOD_TUNNEL_CONF)
        assertTrue(TunnelModel.of(model.active!!, TunnelScope.Family).uploading)
        assertTheProfileIsNowhere()
        gate.complete(Unit)
    }

    /** Ends the test: the activity whose state was saved draws no more. */
    private fun assertTheProfileIsNowhere() {
        val saved = saved()
        // The page itself is there: the search looks at the right state.
        assertTrue(saved.contains("tunnel/family"))
        val logs = ShadowLog.getLogs().joinToString("\n") { "${it.tag} ${it.msg} ${it.throwable?.stackTraceToString().orEmpty()}" }
        for (secret in PROFILE_SECRETS) {
            assertFalse("saved state: $secret", saved.contains(secret))
            assertFalse("log: $secret", logs.contains(secret))
        }
        assertNull(context.getSystemService(ClipboardManager::class.java).primaryClip)
    }

    private fun saved(): String {
        val state = Bundle()
        compose.runOnUiThread { InstrumentationRegistry.getInstrumentation().callActivityOnSaveInstanceState(compose.activity, state) }
        return state.keptText()
    }

    private fun back() {
        compose.onNode(hasContentDescription(text(R.string.ios_back))).performClick()
        compose.waitForIdle()
    }

    private fun words(tag: String): String =
        node(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
}
