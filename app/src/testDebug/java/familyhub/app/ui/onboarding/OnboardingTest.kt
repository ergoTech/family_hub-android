package familyhub.app.ui.onboarding

import android.Manifest
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.OnboardingStep
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.links.HubLink
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivity
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers

/**
 * O1, O1a, O2, O2b and the links that lead to them, on `FakeHub`'s `signed-out` scenario (a device with no hub): what
 * the scanner, the paste button, the address field and the system's intents do. The camera is a source of strings.
 */
@RunWith(RobolectricTestRunner::class)
class OnboardingTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val scope = MainScope()
    private val camera = FakeQrCamera()
    private val pasteboard = CountingPasteboard()

    @Before
    fun grantCamera() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.CAMERA)
    }

    @After
    fun tearDown() = scope.cancel()

    // O1

    @Test
    fun welcomeHasItsWordsAndButtons() {
        show()

        compose.onNodeWithText(text(R.string.app_name)).assertExists()
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
        compose.onNodeWithText(text(R.string.ios_scan_title)).assertExists()
        compose.onNodeWithText(text(R.string.android_paste)).assertExists()
        compose.onNodeWithText(text(R.string.ios_welcome_signin)).assertExists()
        compose.onNodeWithText(text(R.string.ios_welcome_footnote)).assertExists()
        compose.onNodeWithText(text(R.string.ios_welcome_found)).assertDoesNotExist()
    }

    @Test
    fun welcomeListsTheHubsThisDeviceHoldsAKeyForAndOpensTheirSignIn() {
        val known = HubOrigin.parse("https://home.example.org")!!
        val model = AppModel(FakeAppEnvironment(listOf(FakeHub(Scenario.SignedOut)), known = listOf(known)), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model, camera) } }

        compose.onNodeWithText(text(R.string.ios_welcome_found)).assertExists()
        // The list is in the scrolling part, which is short on the test's small screen.
        compose.onNodeWithText("https://home.example.org").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(known, (model.rootOnboarding.path.last() as OnboardingStep.SignIn).origin)
    }

    @Test
    fun aHubWhoseKeyIsLostSaysSoAndStillOpensItsSignIn() {
        val lost = HubOrigin.parse("https://home.example.org")!!
        val fine = HubOrigin.parse("https://demo.example.net")!!
        val env = FakeAppEnvironment(listOf(FakeHub(Scenario.SignedOut)), known = listOf(lost, fine), lost = setOf(lost))
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model, camera) } }

        // One note, under the lost hub's row only.
        compose.onAllNodesWithText(text(R.string.android_key_lost)).assertCountEquals(1)
        compose.onNodeWithText(text(R.string.android_key_lost)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("https://home.example.org").performScrollTo().performClick()
        compose.waitForIdle()

        assertEquals(lost, (model.rootOnboarding.path.last() as OnboardingStep.SignIn).origin)
    }

    // O2: the scanner

    @Test
    fun aScannedJoinLinkOpensTheLinkFlow() {
        val model = show()

        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()
        // The scanner is open: its hint is on screen.
        compose.onNodeWithText(text(R.string.ios_scan_hint)).assertExists()

        scan("https://hub.example.org/join#t=$TOKEN")

        val step = model.rootOnboarding.path.single()
        assertTrue(step is OnboardingStep.Link)
        val link = (step as OnboardingStep.Link).link
        assertEquals("https://hub.example.org", link.hub.string)
        assertEquals(TOKEN, link.token.value)
        compose.onNodeWithText(text(R.string.ios_link_hub, "https://hub.example.org")).assertExists()
        // The token is not shown anywhere.
        compose.onNodeWithText(TOKEN, substring = true).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ios_scan_hint)).assertDoesNotExist()
    }

    @Test
    fun aScannedSetupLinkIsWebOnlyAndGoesToTheBrowserUnchanged() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()
        val url = "https://hub.example.org/setup#t=$TOKEN"

        scan(url)

        // The scanner stays open with the note; no link flow opens.
        compose.onNodeWithText(text(R.string.ios_link_setup_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_link_setup_text)).assertExists()
        assertEquals(listOf<OnboardingStep>(OnboardingStep.Scanner), model.rootOnboarding.path.toList())

        compose.onNodeWithText(text(R.string.ios_link_open_safari)).performClick()

        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(url, started.dataString)
    }

    @Test
    fun aCodeThatIsNotAHubLinkSaysSoAndTheCameraKeepsReading() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()

        scan("https://example.org/join#t=short")
        compose.onNodeWithText(text(R.string.ios_scan_not_hub)).assertExists()
        scan("WIFI:S:home;T:WPA;P:secret;;")
        compose.onNodeWithText(text(R.string.ios_scan_not_hub)).assertExists()
        assertEquals(listOf<OnboardingStep>(OnboardingStep.Scanner), model.rootOnboarding.path.toList())

        scan("https://hub.example.org/join#t=$TOKEN")
        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.Link)
    }

    @Test
    fun anAppLinkIsNotSomethingToScan() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()

        scan("familyhub://open?hub=https://hub.example.org&kind=invite")

        compose.onNodeWithText(text(R.string.ios_scan_not_hub)).assertExists()
        assertEquals(listOf<OnboardingStep>(OnboardingStep.Scanner), model.rootOnboarding.path.toList())
    }

    @Test
    fun upClosesTheScanner() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()

        // Android: Up at the start of the scanner's bar, where iOS's sheet has «Cancel».
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.isEmpty())
        compose.onNodeWithText(text(R.string.ios_welcome_text)).assertExists()
    }

    @Test
    fun withoutACameraTheScannerSaysSoAndOffersNoSettings() {
        show(FakeQrCamera(available = false))
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_scan_camera_denied_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_scan_camera_denied_text)).assertExists()
        compose.onNodeWithText(text(R.string.ios_scan_open_settings)).assertDoesNotExist()
    }

    @Test
    fun aCameraThatCannotStartSaysSoAndOffersNoSettings() {
        show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()

        compose.runOnUiThread { checkNotNull(camera.fail) { "the scanner is not open" }() }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_scan_camera_denied_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_scan_open_settings)).assertDoesNotExist()
    }

    /** Android: after a first «Don't allow» the system still asks, so the screen asks again rather than send to Settings. */
    @Test
    fun aCameraRefusedOnceIsAskedForAgain() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.CAMERA)
        show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()
        val first = shadowOf(compose.activity).lastRequestedPermission
        assertNotNull(first)
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
        answer(first, PackageManager.PERMISSION_DENIED)

        compose.onNodeWithText(text(R.string.android_scan_camera_ask_text)).assertExists()
        compose.onNodeWithText(text(R.string.ios_scan_open_settings)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.android_scan_allow_camera)).performClick()
        compose.waitForIdle()
        val again = shadowOf(compose.activity).lastRequestedPermission
        assertTrue("the system is asked again", again != null && again !== first)
        assertEquals(listOf(Manifest.permission.CAMERA), again.requestedPermissions.toList())

        // The second «no» is for good: the system stops asking, so the screen offers the app's settings instead.
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, false)
        answer(again, PackageManager.PERMISSION_DENIED)
        compose.onNodeWithText(text(R.string.android_scan_allow_camera)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ios_scan_open_settings)).assertExists()
    }

    /**
     * Answers the system's permission dialog as the framework does: it clears the activity's pending request first,
     * which a direct `onRequestPermissionsResult` skips, so a second request would get an empty «no» at once.
     */
    private fun answer(request: ShadowActivity.PermissionsRequest, result: Int) {
        compose.runOnUiThread {
            ReflectionHelpers.setField(compose.activity, "mHasCurrentPermissionsRequest", false)
            compose.activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(result))
        }
        compose.waitForIdle()
    }

    @Test
    fun aRefusedCameraPermissionOffersTheAppSettings() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.CAMERA)
        show()
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()

        // The system asked; the person said no for good (the system no longer asks: no rationale).
        val asked = shadowOf(compose.activity).lastRequestedPermission
        assertNotNull(asked)
        assertEquals(listOf(Manifest.permission.CAMERA), asked.requestedPermissions.toList())
        compose.runOnUiThread {
            compose.activity.onRequestPermissionsResult(
                asked.requestCode,
                arrayOf(Manifest.permission.CAMERA),
                intArrayOf(PackageManager.PERMISSION_DENIED),
            )
        }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_scan_camera_denied_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_scan_open_settings)).performClick()
        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, started.action)
        assertEquals("package:${context.packageName}", started.dataString)
    }

    // Up and the system's pages

    @Test
    fun upOnAPushedStepGoesBack() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_welcome_signin)).performClick()
        compose.waitForIdle()
        assertTrue(model.rootOnboarding.path.last() is OnboardingStep.Address)

        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.isEmpty())
        // O1 is the root of the app's first screen: no Up there.
        compose.onNodeWithContentDescription(text(R.string.ios_back)).assertDoesNotExist()
    }

    @Test
    fun aLinkThatNoAppOpensSaysSo() {
        shadowOf(context as Application).checkActivities(true)
        openInBrowser(context, "https://hub.example.org/setup#t=$TOKEN")

        assertEquals(text(R.string.android_no_browser), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun theScreenLockButtonOpensTheSecuritySettings() {
        openScreenLockSettings(context)

        assertEquals(android.provider.Settings.ACTION_SECURITY_SETTINGS, shadowOf(context as Application).nextStartedActivity.action)
    }

    // The clipboard

    @Test
    fun theClipboardIsNotReadUntilPasteIsTapped() {
        val model = show(pasteboard = pasteboard)
        pasteboard.text = "https://hub.example.org/join#t=$TOKEN"

        // O1, the scanner and back, and the address screen: no read.
        compose.onNodeWithText(text(R.string.ios_scan_title)).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_welcome_signin)).performClick()
        compose.waitForIdle()
        assertEquals(0, pasteboard.reads)
        assertEquals(0, pasteboard.clears)
        assertTrue(model.rootOnboarding.path.last() is OnboardingStep.Address)
    }

    @Test
    fun pastingAJoinLinkOpensItAndEmptiesTheClipboard() {
        val model = show(pasteboard = pasteboard)
        pasteboard.text = "  https://hub.example.org/join#t=$TOKEN\n"

        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()

        assertEquals(1, pasteboard.reads)
        assertEquals(1, pasteboard.clears)
        assertNull(pasteboard.text)
        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.Link)
    }

    @Test
    fun pastingSomethingElseSaysSoAndKeepsTheClipboard() {
        val model = show(pasteboard = pasteboard)
        pasteboard.text = "grocery list: milk, eggs"

        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_paste_not_link)).assertExists()
        assertEquals(0, pasteboard.clears)
        assertEquals("grocery list: milk, eggs", pasteboard.text)
        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    @Test
    fun pastingWithAnEmptyClipboardSaysNotALink() {
        show(pasteboard = pasteboard)

        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_paste_not_link)).assertExists()
        assertEquals(0, pasteboard.clears)
    }

    @Test
    fun aSetupLinkInTheClipboardIsNotALinkToPaste() {
        val model = show(pasteboard = pasteboard)
        pasteboard.text = "https://hub.example.org/setup#t=$TOKEN"

        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_paste_not_link)).assertExists()
        assertEquals(0, pasteboard.clears)
        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    @Test
    fun theSystemClipboardIsEmptiedAfterALinkWasPasted() {
        val manager = context.getSystemService(ClipboardManager::class.java)
        manager.setPrimaryClip(ClipData.newPlainText("link", "https://hub.example.org/join#t=$TOKEN"))
        val model = show()

        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.Link)
        assertNull(manager.primaryClip)
    }

    // O2b, the link `familyhub://open` leads to

    @Test
    fun anAppLinkOpensThePasteScreenForThatHubOnly() {
        val model = show(pasteboard = pasteboard)

        compose.runOnUiThread { model.openAppLink("familyhub://open?hub=https%3A%2F%2Fhub.example.org&kind=device") }
        compose.waitForIdle()

        assertEquals(
            OnboardingStep.Paste(HubOrigin.parse("https://hub.example.org")!!, HubLink.Kind.DEVICE),
            model.rootOnboarding.path.single(),
        )
        compose.onNodeWithText(text(R.string.ios_paste_title_device)).assertExists()
        compose.onNodeWithText(text(R.string.ios_paste_text)).assertExists()
        compose.onNodeWithText(text(R.string.ios_link_hub, "https://hub.example.org")).assertExists()

        // A link of another hub is refused, and stays on the clipboard.
        pasteboard.text = "https://other.example.org/join#t=$TOKEN"
        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_paste_other_hub, "https://other.example.org")).assertExists()
        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.Paste)
        assertEquals(0, pasteboard.clears)

        // A link of that hub opens its flow.
        pasteboard.text = "https://hub.example.org/join#t=$TOKEN"
        compose.onNodeWithText(text(R.string.android_paste)).performClick()
        compose.waitForIdle()
        // On top of the paste screen, as on iOS: back goes to it.
        assertEquals(2, model.rootOnboarding.path.size)
        val step = model.rootOnboarding.path.last()
        assertTrue(step is OnboardingStep.Link)
        assertEquals("https://hub.example.org", (step as OnboardingStep.Link).link.hub.string)
        assertEquals(1, pasteboard.clears)
    }

    @Test
    fun theTitleFollowsTheKindOfTheLink() {
        val model = show()
        val titles = mapOf(
            "invite" to R.string.ios_paste_title_invite,
            "device" to R.string.ios_paste_title_device,
            "recovery" to R.string.ios_paste_title_recovery,
        )
        for ((kind, title) in titles) {
            compose.runOnUiThread { model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=$kind") }
            compose.waitForIdle()
            compose.onNodeWithText(text(title)).assertExists()
        }
        compose.runOnUiThread { model.openAppLink("familyhub://open?hub=https://hub.example.org") }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_paste_title)).assertExists()
    }

    @Test
    fun aTokenInTheAppLinkIsNeverRead() {
        val model = show(pasteboard = pasteboard)

        compose.runOnUiThread {
            model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=device&t=$TOKEN")
        }
        compose.waitForIdle()

        // Only the paste screen: no link flow, and the token is nowhere on screen or in the step.
        val step = model.rootOnboarding.path.single()
        assertTrue(step is OnboardingStep.Paste)
        assertFalse(step.toString().contains(TOKEN))
        compose.onNodeWithText(TOKEN, substring = true).assertDoesNotExist()
        assertEquals(0, pasteboard.reads)
    }

    @Test
    fun aTokenInTheFragmentOfAnAppLinkIsNeverReadEither() {
        val model = show()

        compose.runOnUiThread { model.openAppLink("familyhub://open?hub=https://hub.example.org#t=$TOKEN") }
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.Paste)
    }

    @Test
    fun anHttpsLinkHandedToTheAppIsRefused() {
        val model = show()

        compose.runOnUiThread { model.openAppLink("https://hub.example.org/join#t=$TOKEN") }
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    // O1a

    @Test
    fun aConnectLinkPrefillsTheAddressAndAsksToConfirmIt() {
        val model = show()

        compose.runOnUiThread { model.openAppLink("familyhub://open?hub=https://hub.example.org&kind=connect") }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_address_linked_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_address_linked_text)).assertExists()
        compose.onNodeWithText("https://hub.example.org").assertExists()

        compose.onNodeWithText(text(R.string.ios_address_continue)).performClick()
        compose.waitForIdle()

        assertEquals(HubOrigin.parse("https://hub.example.org")!!, (model.rootOnboarding.path.last() as OnboardingStep.SignIn).origin)
    }

    @Test
    fun aTypedAddressOpensSignInAndARefusedOneSaysSo() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_welcome_signin)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_address_title)).assertExists()

        compose.onNode(hasSetTextAction()).performTextInput("http://hub.example.org")
        compose.onNodeWithText(text(R.string.ios_address_continue)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_address_refused)).assertExists()

        compose.runOnUiThread { (model.rootOnboarding.path.last() as OnboardingStep.Address).flow.text = " Hub.Example.org/path " }
        compose.onNodeWithText(text(R.string.ios_address_continue)).performClick()
        compose.waitForIdle()

        assertEquals(HubOrigin.parse("https://hub.example.org")!!, (model.rootOnboarding.path.last() as OnboardingStep.SignIn).origin)
    }

    @Test
    fun continueIsOffWhileTheFieldIsBlank() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_welcome_signin)).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_address_continue)).assertIsNotEnabled()
        val flow = (model.rootOnboarding.path.last() as OnboardingStep.Address).flow
        assertFalse(flow.canGoOn)
        compose.runOnUiThread { flow.text = "   " }
        assertFalse(flow.canGoOn)
    }

    @Test
    fun aJoinLinkTypedAsTheAddressOpensItsFlow() {
        val model = show()
        compose.onNodeWithText(text(R.string.ios_welcome_signin)).performClick()
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).performTextInput("https://hub.example.org/join#t=$TOKEN")
        compose.onNodeWithText(text(R.string.ios_address_continue)).performClick()
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.last() is OnboardingStep.Link)
    }

    // «Share»

    @Test
    fun aSharedJoinLinkOpensItsFlow() {
        val model = show()

        compose.runOnUiThread { model.receiveShared("https://hub.example.org/join#t=$TOKEN\n") }
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.Link)
        compose.onNodeWithText(text(R.string.ios_link_hub, "https://hub.example.org")).assertExists()
    }

    @Test
    fun aSharedSetupLinkIsWebOnly() {
        val model = show()
        val url = "https://hub.example.org/setup#t=$TOKEN"

        compose.runOnUiThread { model.receiveShared(url) }
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.single() is OnboardingStep.WebOnly)
        compose.onNodeWithText(text(R.string.ios_link_setup_title)).assertExists()
        compose.onNodeWithText(text(R.string.ios_link_open_safari)).performClick()
        assertEquals(url, shadowOf(context as Application).nextStartedActivity.dataString)
    }

    @Test
    fun aSharedTextThatIsNotALinkLeavesANoteOnTheWelcomeScreen() {
        val model = show()

        compose.runOnUiThread { model.receiveShared("see you at 6") }
        compose.waitForIdle()

        compose.onNodeWithText(text(R.string.ios_paste_not_link)).assertExists()
        assertTrue(model.rootOnboarding.path.isEmpty())
    }

    @Test
    fun aHugeSharedTextIsNotParsed() {
        val model = show()

        compose.runOnUiThread { model.receiveShared("https://hub.example.org/join#t=$TOKEN" + " ".repeat(AppModel.MAX_LINK_LENGTH)) }
        compose.waitForIdle()

        assertTrue(model.rootOnboarding.path.isEmpty())
        compose.onNodeWithText(text(R.string.ios_paste_not_link)).assertExists()
    }

    // Helpers

    private fun show(camera: QrCamera = this.camera, pasteboard: Pasteboard? = null): AppModel {
        val model = AppModel(FakeAppEnvironment(FakeHub(Scenario.SignedOut)), scope)
        compose.setContent {
            CompositionLocalProvider(LocalPasteboard provides pasteboard) {
                FamilyHubTheme(darkTheme = false) { AppRoot(model, camera) }
            }
        }
        compose.waitForIdle()
        return model
    }

    private fun scan(payload: String) {
        compose.runOnUiThread { checkNotNull(camera.feed) { "the scanner is not open" }(payload) }
        compose.waitForIdle()
    }

    private fun text(@StringRes id: Int) = context.getString(id)

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private companion object {
        /** 43 base64url characters. */
        val TOKEN = "Zm9vYmFyLXRva2VuXzAxMjM0NTY3ODlBQkNERUZHSEl".also { check(it.length == 43) }
    }
}

/** A camera that shows nothing and reads what the test feeds it. */
private class FakeQrCamera(private val available: Boolean = true) : QrCamera {
    var feed: ((String) -> Unit)? = null

    /** What the camera does when it cannot start. */
    var fail: (() -> Unit)? = null

    override fun isAvailable(context: Context) = available

    @Composable
    override fun Preview(modifier: Modifier, onUnavailable: () -> Unit, onCode: (String) -> Unit) {
        SideEffect {
            feed = onCode
            fail = onUnavailable
        }
        Box(modifier)
    }
}

/** A clipboard that counts what the app does to it. */
private class CountingPasteboard : Pasteboard {
    var text: String? = null
    var reads = 0
    var clears = 0

    override fun read(): String? {
        reads++
        return text
    }

    override fun clear() {
        clears++
        text = null
    }
}
