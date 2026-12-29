package familyhub.app.ui.tabs

import android.Manifest
import android.app.Application
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ModuleFormModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.GOOD_CODE
import familyhub.app.ui.SCAN_REFUSAL
import familyhub.app.ui.ScanRig
import familyhub.app.ui.tunnel.FeedCamera
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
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
import org.robolectric.shadows.ShadowSystemClock

/** A form's `scan: qr` field: the camera of the one-field form, and the button of any other. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class FormScanTest {
    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val camera = FeedCamera()
    private val system = Permissions()
    private var rig: ScanRig? = null
    private var outcome: ModuleFormModel.Outcome? = null

    @After
    fun tearDown() {
        rig?.close()
    }

    /** The system's permission question: answered at once with [answer], and counted. */
    private class Permissions : ActivityResultRegistry(), ActivityResultRegistryOwner {
        var answer = false
        var asked = 0

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            asked++
            dispatchResult(requestCode, answer)
        }

        override val activityResultRegistry: ActivityResultRegistry get() = this
    }

    private fun grant() = shadowOf(context).grantPermissions(Manifest.permission.CAMERA)

    private fun show(rig: ScanRig = ScanRig(), camera: FeedCamera = this.camera): ScanRig {
        this.rig = rig
        compose.setContent {
            val scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides system, LocalQrCamera provides camera) {
                FamilyHubTheme(darkTheme = false) {
                    ModuleFormDialog(rig.model, close = {}, submit = { scope.launch { outcome = rig.model.submit() } })
                }
            }
        }
        compose.waitForIdle()
        return rig
    }

    private fun scan(code: String) {
        compose.runOnIdle { camera.feed!!(code) }
    }

    private fun absent(tag: String) = compose.onNodeWithTag(tag).assertDoesNotExist()

    @Test
    fun theOneFieldFormOpensOnTheCameraAndACodeSendsIt() {
        grant()
        val rig = show()

        compose.onNodeWithTag("scan.viewfinder").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.ios_forms_scan_title)).assertIsDisplayed()
        absent("field.code")
        absent("form.submit")

        scan(GOOD_CODE)
        compose.waitForIdle()

        assertEquals(listOf(GOOD_CODE), rig.sent)
        assertTrue(outcome is ModuleFormModel.Outcome.Done)
        assertEquals("nothing was asked", 0, system.asked)
    }

    @Test
    fun theFirstTimeTheCameraIsAskedForAndAllowedItOpens() {
        system.answer = true
        show()

        assertEquals(1, system.asked)
        compose.onNodeWithTag("scan.viewfinder").assertIsDisplayed()
    }

    @Test
    fun withoutThePermissionTheFormOpensOnItsField() {
        val rig = show()

        assertEquals(1, system.asked)
        compose.onNodeWithTag("field.code").assertIsDisplayed()
        compose.onNodeWithText(context.getString(R.string.ios_tabs_field_scan_denied)).assertIsDisplayed()
        compose.onNodeWithTag("scan.allow").assertIsDisplayed()
        absent("scan.viewfinder")
        absent("scan.camera")

        compose.onNodeWithTag("field.code").performTextInput(GOOD_CODE)
        compose.onNodeWithTag("form.submit").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf(GOOD_CODE), rig.sent)
    }

    @Test
    fun aCameraRefusedEarlierIsNotAskedForAgainByItself() {
        shadowOf(context.packageManager).setShouldShowRequestPermissionRationale(Manifest.permission.CAMERA, true)
        show()

        assertEquals(0, system.asked)
        compose.onNodeWithTag("field.code").assertIsDisplayed()

        // The person asks for it: the system's question, and with a yes the way back to the camera.
        system.answer = true
        compose.onNodeWithTag("scan.allow").performClick()
        compose.waitForIdle()
        assertEquals(1, system.asked)
        compose.onNodeWithTag("scan.camera").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("scan.viewfinder").assertIsDisplayed()
    }

    @Test
    fun withTalkBackTheFormOpensOnItsFieldAndTheCameraStaysOneTapAway() {
        grant()
        shadowOf(context.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
        show()

        compose.onNodeWithTag("field.code").assertIsDisplayed()
        absent("scan.viewfinder")
        compose.onNodeWithTag("scan.camera").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("scan.viewfinder").assertIsDisplayed()
    }

    @Test
    fun withoutACameraTheFormIsJustItsField() {
        show(camera = FeedCamera(available = false))

        compose.onNodeWithTag("field.code").assertIsDisplayed()
        absent("scan.camera")
        absent("scan.allow")
        absent("field.code.scan")
        assertEquals(0, system.asked)
    }

    @Test
    fun theCodeCanBeTypedInstead() {
        grant()
        val rig = show()

        compose.onNodeWithTag("scan.manual").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("field.code").performTextInput(GOOD_CODE)
        compose.onNodeWithTag("form.submit").performClick()
        compose.waitForIdle()

        assertEquals(listOf(GOOD_CODE), rig.sent)
    }

    @Test
    fun aRefusalShowsOverTheCameraAndScanningGoesOn() {
        grant()
        val rig = show()
        compose.mainClock.autoAdvance = false

        scan("OLD")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithText(SCAN_REFUSAL).assertIsDisplayed()
        compose.onNodeWithTag("scan.viewfinder").assertExists()
        // Nothing is taken while it shows.
        scan(GOOD_CODE)
        assertEquals(listOf("OLD"), rig.sent)

        ShadowSystemClock.advanceBy(Duration.ofMillis(1_500))
        scan("OLD")
        compose.mainClock.advanceTimeBy(2_100)
        absent("scan.refused")
        assertNull(rig.model.problem)
        assertEquals("the field is as it was", "", rig.model.values["code"].orEmpty())
        // Still in front of the camera: the refused code is not sent again.
        ShadowSystemClock.advanceBy(Duration.ofMillis(1_500))
        scan("OLD")
        assertEquals(listOf("OLD"), rig.sent)

        scan(GOOD_CODE)
        compose.mainClock.advanceTimeByFrame()
        assertEquals(listOf("OLD", GOOD_CODE), rig.sent)
    }

    @Test
    fun aRefusalGoesEvenWhenTheFormTakesLongToReadAgain() {
        grant()
        val rig = show()
        val reread = CompletableDeferred<Unit>()
        rig.slowReread = reread
        compose.mainClock.autoAdvance = false

        scan("OLD")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(3_000)
        assertTrue("still being read", rig.model.saving)
        compose.runOnIdle { reread.complete(Unit) }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeByFrame()
        compose.onNodeWithTag("scan.refused").assertExists()
        compose.mainClock.advanceTimeBy(2_100)

        absent("scan.refused")
        assertNull(rig.model.problem)
    }

    @Test
    fun aRefusedCodeShownAgainAfterAWhileIsSentAgain() {
        grant()
        val rig = show()
        compose.mainClock.autoAdvance = false

        scan("OLD")
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(2_100)
        ShadowSystemClock.advanceBy(Duration.ofMillis(2_100))
        scan("OLD")
        compose.mainClock.advanceTimeByFrame()

        assertEquals(listOf("OLD", "OLD"), rig.sent)
    }

    @Test
    fun aFieldAmongOthersGetsAButtonAndTheCodeFillsItWithoutSending() {
        grant()
        val rig = show(ScanRig(others = true))

        compose.onNodeWithTag("field.name").assertExists()
        absent("field.name.scan")
        compose.onNodeWithTag("field.code.scan").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(context.getString(R.string.ios_tabs_field_scan_hint)).assertIsDisplayed()

        scan(GOOD_CODE)
        compose.waitForIdle()

        compose.onNodeWithTag("field.code").assertTextContains(GOOD_CODE)
        absent("scan.close")
        assertTrue(rig.sent.isEmpty())
    }

    @Test
    fun theButtonsScannerSaysWhereToAllowTheCamera() {
        show(ScanRig(others = true))
        assertEquals("the form itself asks for nothing", 0, system.asked)

        compose.onNodeWithTag("field.code.scan").performClick()
        compose.waitForIdle()

        assertEquals(1, system.asked)
        compose.onNodeWithText(context.getString(R.string.ios_tabs_field_scan_denied)).assertIsDisplayed()
        compose.onNodeWithTag("scan.close").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("field.code").assertIsDisplayed()
    }

    @Test
    fun anOptionalScanFieldDoesNotOpenOnTheCamera() {
        grant()
        show(ScanRig(required = false))

        compose.onNodeWithTag("field.code").assertIsDisplayed()
        compose.onNodeWithTag("field.code.scan").assertIsDisplayed()
        absent("scan.viewfinder")
    }
}
