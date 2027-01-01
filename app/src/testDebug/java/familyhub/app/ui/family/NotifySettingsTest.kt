package familyhub.app.ui.family

import familyhub.app.ui.offTheBar
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.push.NotifyKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Family → «Notifications and calls» through the whole app on a `FakeHub`: the honest note, the switches, and the
 * optimistic switch that flips back when the hub says no. Android's own cases: the iPhone app's UI tests have no case
 * for this page.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class NotifySettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** A client whose switch writes wait for [gate] and then pass, or fail with what the gate holds. */
    private class GatedApi(private val fake: FakeHub) : HubApi by fake {
        var gate: CompletableDeferred<Throwable?>? = null
        var reached = 0

        override suspend fun setNotify(moduleId: String, kind: NotifyKind, on: Boolean) {
            reached++
            gate?.await()?.let { throw it }
            fake.setNotify(moduleId, kind, on)
        }
    }

    private class Rig(val model: AppModel, val fake: FakeHub, val api: GatedApi)

    private fun rig(conditions: FakeHub.Conditions = FakeHub.Conditions()): Rig {
        val fake = FakeHub(Scenario.Default, conditions, stepUpFresh = true)
        val api = GatedApi(fake)
        val env = FakeAppEnvironment(listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) }, client = { api })
        return Rig(AppModel(env, scope), fake, api)
    }

    /** The app open on the page. */
    private fun open(rig: Rig) {
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.push_title)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    /** As the page names it: the diary has a tab, so it goes by the tab's label, not by the settings' name. */
    private fun moduleName(rig: Rig, id: String): String =
        if (id == "school") "Diary" else runBlocking { rig.fake.notifySettings() }.modules.first { it.id == id }.name

    /** The switch row of [kind] of the module [id], as a screen reader names it. */
    private fun row(rig: Rig, id: String, @StringRes kind: Int) =
        compose.onNodeWithContentDescription(text(R.string.android_notify_switch_description, moduleName(rig, id), text(kind)))

    @Test
    fun theSwitchesAndTheDevicesAreShown() {
        val rig = rig()
        open(rig)
        compose.onNode(offTheBar(moduleName(rig, "school"))).assertExists()
        row(rig, "school", R.string.push_alerts).assertIsOn()
        row(rig, "school", R.string.push_calls).assertIsOn()
        // The seed turned the album's alerts off, and the album declares no calls.
        row(rig, "photos", R.string.push_alerts).assertIsOff()
        row(rig, "photos", R.string.push_calls).assertDoesNotExist()
        // The seed's old iPhone: its ring and «Remove», no tests. This environment has no phone of its own to offer.
        compose.onNodeWithText(text(R.string.push_devices)).assertExists()
        val ring = text(R.string.android_notify_switch_description, "iPhone", text(R.string.push_device_ring))
        compose.onNodeWithContentDescription(ring).assertIsOff()
        compose.onNodeWithText(text(R.string.push_test_call)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.push_thisphone_on)).assertDoesNotExist()

        // «Remove» asks first.
        compose.onNodeWithText(text(R.string.push_device_remove)).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.push_device_remove_confirm)).assertExists()
        compose.onAllNodesWithText(text(R.string.push_device_remove)).onLast().performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.push_devices_none)).assertExists()
    }

    @Test
    fun aSwitchFlipsAtOnceAndIsKeptOnTheHub() {
        val rig = rig()
        val gate = CompletableDeferred<Throwable?>().also { rig.api.gate = it }
        open(rig)
        row(rig, "school", R.string.push_calls).performClick()
        compose.waitForIdle()
        assertEquals("the write is on its way", 1, rig.api.reached)
        row(rig, "school", R.string.push_calls).assertIsOff()

        gate.complete(null)
        compose.waitForIdle()
        row(rig, "school", R.string.push_calls).assertIsOff()
        val school = runBlocking { rig.fake.notifySettings() }.modules.first { it.id == "school" }
        assertFalse(school.call)
        assertTrue(school.alert)
        compose.onNodeWithText(text(R.string.error_title)).assertDoesNotExist()
    }

    @Test
    fun aSwitchFlipsBackAndTheHubsRefusalIsSaidWhenTheHubSaysNo() {
        val rig = rig()
        val gate = CompletableDeferred<Throwable?>().also { rig.api.gate = it }
        open(rig)
        row(rig, "school", R.string.push_alerts).performClick()
        compose.waitForIdle()
        row(rig, "school", R.string.push_alerts).assertIsOff()

        gate.complete(HubError(HubErrorCode.Invalid, 400, "no"))
        compose.waitForIdle()
        row(rig, "school", R.string.push_alerts).assertIsOn()
        compose.onNodeWithText(text(R.string.error_title)).assertExists()
        assertTrue("the hub kept its switch", runBlocking { rig.fake.notifySettings() }.modules.first { it.id == "school" }.alert)

        compose.onNodeWithText(text(R.string.common_ok)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.error_title)).assertDoesNotExist()
    }

    @Test
    fun aSwitchAlsoFlipsBackWhenTheHubDoesNotAnswer() {
        val rig = rig()
        val gate = CompletableDeferred<Throwable?>().also { rig.api.gate = it }
        open(rig)
        row(rig, "photos", R.string.push_alerts).performClick()
        compose.waitForIdle()
        row(rig, "photos", R.string.push_alerts).assertIsOn()
        gate.complete(HubError.unreachable())
        compose.waitForIdle()
        row(rig, "photos", R.string.push_alerts).assertIsOff()
    }

    @Test
    fun aHubWithoutPushesHasNoRowAndNoSwitches() {
        val rig = rig(FakeHub.Conditions(pushOff = true))
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(rig.model) } }
        compose.runOnUiThread { rig.model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.push_title)).assertDoesNotExist()
    }
}
