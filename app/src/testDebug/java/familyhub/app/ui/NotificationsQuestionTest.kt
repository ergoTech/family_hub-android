package familyhub.app.ui

import android.content.Context
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.NotificationPermission
import familyhub.app.model.PhoneDevice
import familyhub.app.model.PushTokens
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import familyhub.hubkit.push.InMemoryPushEntryStore
import kotlinx.coroutines.Dispatchers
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

/**
 * The app's screen about notifications and the system's question after it, from the root ([AppRoot]). The screen's cases
 * of `PushFlowTests` (`fh:ios/FamilyHubTests/Push/PushFlowTests.swift`, family-hub v1.23.0): shown once for a hub that
 * pushes (`theScreenShowsOnceForAHubThatSendsPushes`), never for one that does not (`aHubThatSendsNoPushesNeverAsks`),
 * «Allow» and «Not Now», and the registration that goes on whatever the person says
 * (`callsAreRegisteredWhenTheSystemSaysNo`).
 */
@RunWith(RobolectricTestRunner::class)
class NotificationsQuestionTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    private class Permission : NotificationPermission {
        override var canAsk = true
            private set

        override fun asked() {
            canAsk = false
        }
    }

    private class System : ActivityResultRegistry(), ActivityResultRegistryOwner {
        /** What was asked for, with the code to answer it by. */
        val asked = mutableListOf<Pair<Int, Any?>>()
        override val activityResultRegistry get() = this

        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            asked += requestCode to input
        }
    }

    private val permission = Permission()
    private val system = System()

    private lateinit var hub: FakeHub
    private val entries = InMemoryPushEntryStore()

    private fun model(fcm: Boolean = true): AppModel {
        hub = FakeHub(conditions = FakeHub.Conditions(fcm = fcm))
        val phone = PhoneDevice(
            entries = entries, keyring = null, publicApi = hub, bundle = "org.example.app", language = { "uk" },
            tokens = object : PushTokens {
                override val available = true
                override suspend fun token() = "fcm-token-of-this-phone:0001"
            },
            scope = scope, work = Dispatchers.Main.immediate,
        )
        return AppModel(FakeAppEnvironment(listOf(hub), phone = phone, notifications = permission), scope)
    }

    private fun show(model: AppModel): StateRestorationTester {
        val screen = StateRestorationTester(compose)
        screen.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides system) { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        }
        compose.runOnIdle { model.start() }
        compose.waitForIdle()
        return screen
    }

    private fun text(id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private fun allow() = compose.onNodeWithText(text(R.string.push_prompt_allow))

    private fun onHub() = entries.entries().singleOrNull()?.let { entry ->
        runBlocking { hub.notifySettings() }.devices.singleOrNull { it.id == entry.deviceId }
    }

    @Test
    fun theFirstHubThatCanPushBringsTheScreenOnce() {
        val model = model()
        val screen = show(model)
        compose.onNodeWithText(text(R.string.push_prompt_text)).assertExists()
        assertTrue("the system is not asked yet", system.asked.isEmpty())

        screen.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        allow().performClick()
        compose.waitForIdle()
        assertEquals(listOf(android.Manifest.permission.POST_NOTIFICATIONS), system.asked.map { it.second })
        allow().assertDoesNotExist()
        assertTrue("no answer yet", permission.canAsk)

        screen.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals("a rotation does not ask again", 1, system.asked.size)

        compose.runOnIdle { system.dispatchResult(system.asked.single().first, false) }
        compose.waitForIdle()
        assertFalse("a no is an answer", permission.canAsk)
        allow().assertDoesNotExist()
        // The phone is on the hub all the same: on Android 14 and newer its calls ring.
        assertTrue(onHub()!!.alerts)
        assertTrue(onHub()!!.ring)
    }

    @Test
    fun notNowAsksTheSystemNothingAndNeverAgain() {
        show(model())
        compose.onNodeWithText(text(R.string.push_prompt_notnow)).performClick()
        compose.waitForIdle()
        allow().assertDoesNotExist()
        assertTrue(system.asked.isEmpty())
        assertFalse(permission.canAsk)
        assertTrue(onHub()!!.alerts)
    }

    @Test
    fun aHubThatCannotPushToThisPhoneAsksNothing() {
        show(model(fcm = false))
        allow().assertDoesNotExist()
        assertTrue(system.asked.isEmpty())
    }
}
