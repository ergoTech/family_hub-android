package familyhub.app.ui

import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.core.app.ActivityOptionsCompat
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The system's question about notifications, from the root ([AppRoot]). */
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

    private fun model(fcm: Boolean = true): AppModel {
        val hub = FakeHub(conditions = FakeHub.Conditions(fcm = fcm))
        val phone = PhoneDevice(
            entries = InMemoryPushEntryStore(), keyring = null, publicApi = hub, bundle = "org.example.app", language = { "uk" },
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

    @Test
    fun theFirstHubThatCanPushBringsTheQuestionOnce() {
        val model = model()
        val screen = show(model)
        assertEquals(listOf(android.Manifest.permission.POST_NOTIFICATIONS), system.asked.map { it.second })
        assertTrue("no answer yet", permission.canAsk)

        screen.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals("a rotation does not ask again", 1, system.asked.size)

        compose.runOnIdle { system.dispatchResult(system.asked.single().first, false) }
        compose.waitForIdle()
        assertFalse("a no is an answer", permission.canAsk)
    }

    @Test
    fun aHubThatCannotPushToThisPhoneAsksNothing() {
        show(model(fcm = false))
        assertTrue(system.asked.isEmpty())
    }
}
