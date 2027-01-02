package familyhub.app.ui.family

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.NotificationPermission
import familyhub.app.model.PhoneDevice
import familyhub.app.model.PushOffStore
import familyhub.app.model.PushTokens
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.push.InMemoryPushEntryStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * «Notifications and calls» for a phone that gets pushes: the rows about what the system keeps from it, its tests and
 * «Get them on this device».
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class NotifyDevicesScreenTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val hub = FakeHub(conditions = FakeHub.Conditions(fcm = true), stepUpFresh = true)
    private val off = PushOffStore.InMemory()
    private var allowed = true
    private var fullScreen = true

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int) = context.getString(id)

    private fun open() {
        val phone = PhoneDevice(
            entries = InMemoryPushEntryStore(), keyring = null, publicApi = hub, bundle = "org.example.app",
            language = { "en" },
            tokens = object : PushTokens {
                override val available = true
                override suspend fun token() = "fcm-token-of-this-phone:0001"
            },
            scope = scope, work = Dispatchers.Main.immediate, off = off,
        )
        val permission = object : NotificationPermission {
            override val canAsk = false
            override fun asked() = Unit
            override val allowed get() = this@NotifyDevicesScreenTest.allowed
            override val fullScreenCalls get() = fullScreen
        }
        val env = FakeAppEnvironment(
            listOf(hub), language = { "en" }, phone = phone, notifications = permission,
            words = { id, args -> context.getString(id, *args.toTypedArray()) },
        )
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        click(R.string.push_title)
    }

    private fun click(@StringRes id: Int) {
        compose.onNodeWithText(text(id)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun opened(): Intent? = shadowOf(compose.activity).nextStartedActivity

    /** The person leaves for the system's settings and comes back. */
    private fun awayAndBack() {
        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
    }

    @Test
    fun theNotificationsRowOpensTheSettingsAndGoesOnceTheyAreOn() {
        allowed = false
        open()
        // Robolectric runs the target SDK, which is past the boundary.
        compose.onNodeWithText(text(R.string.push_system_off_footer)).assertExists()
        click(R.string.push_system_off)
        val page = opened()!!
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, page.action)
        assertEquals(context.packageName, page.getStringExtra(Settings.EXTRA_APP_PACKAGE))

        allowed = true
        awayAndBack()
        compose.onNodeWithText(text(R.string.push_system_off)).assertDoesNotExist()
    }

    @Test
    fun onlyAndroid14AndNewerSaysThatCallsStillRingWithoutNotifications() {
        for (sdk in 30..33) assertEquals("API $sdk", R.string.android_notify_system_off_no_calls, systemOffFooter(sdk))
        for (sdk in 34..36) assertEquals("API $sdk", R.string.push_system_off_footer, systemOffFooter(sdk))
    }

    @Test
    fun theFullScreenRowOpensItsSettingAndGoesOnceAllowed() {
        fullScreen = false
        open()
        click(R.string.android_notify_fullscreen_off)
        val page = opened()!!
        assertEquals(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, page.action)
        assertEquals("package:${context.packageName}", page.dataString)

        fullScreen = true
        awayAndBack()
        compose.onNodeWithText(text(R.string.android_notify_fullscreen_off)).assertDoesNotExist()
    }

    @Test
    fun theTestButtonsAskTheHubToPushThisPhone() {
        open()
        click(R.string.push_test_call)
        assertEquals(FakeHub.FakePush.Type.CALL, hub.sentPushes().last().type)
        click(R.string.push_test_alert)
        assertEquals(FakeHub.FakePush.Type.ALERT, hub.sentPushes().last().type)
    }

    @Test
    fun getThemOnThisDevicePutsTheRemovedPhoneOnTheHub() {
        val origin = HubOrigin.parse(hub.origin)!!
        off.set(origin, hub.viewerId()!!, true)
        open()
        val before = runBlocking { hub.notifySettings() }.devices.size
        click(R.string.push_thisphone_on)
        assertEquals(before + 1, runBlocking { hub.notifySettings() }.devices.size)
        compose.onNodeWithText(text(R.string.push_thisphone_on)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.push_test_call)).assertExists()
        assertNull(opened())
    }
}
