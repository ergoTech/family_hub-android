package familyhub.app.ui.admin

import android.content.Context
import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.AlertsModel
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.fakehub.FakeHub
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant

/** What the administrator feels: a warning when something was taken away, a success when something was done. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1200dp-xhdpi")
class AdminHapticsTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var time: Instant = Instant.parse("2026-12-12T12:00:00Z")
    private val fake = FakeHub(now = { time }, stepUpFresh = true)
    private val played = mutableListOf<HapticFeedbackType>()

    private val haptics = object : HapticFeedback {
        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            played += hapticFeedbackType
        }
    }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun theRootWarnsOfWhatAPageOverItTookAway() {
        val (_, store) = store()
        show { AdminScreen(store, goHome = {}, open = {}) }
        listOf(
            AdminStore.Flash.FamilyDeleted("Rivera"),
            AdminStore.Flash.KeptWiped("weather"),
            AdminStore.Flash.RecoveryRevoked,
        ).forEach {
            compose.runOnUiThread { store.say(it) }
            compose.waitForIdle()
        }
        assertEquals(List(3) { HapticFeedbackType.LongPress }, played)
    }

    @Test
    fun theFamilyPageWarnsOfARevokedLink() {
        val (hub, store) = store()
        show { FamilySheetScreen(hub, store, "acc_kowalscy", openRecovery = {}, close = {}) }
        compose.runOnUiThread { store.say(AdminStore.Flash.RecoveryRevoked) }
        compose.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.LongPress), played)
    }

    @Test
    fun savedTelegramSettingsAreASuccess() {
        val (hub, store) = store()
        val alerts = AlertsModel(hub)
        show { AlertsContent(hub, store, alerts, openTelegram = {}, openModule = {}, back = {}) }
        compose.runOnUiThread { alerts.telegramSaved() }
        compose.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.Confirm), played)
    }

    @Test
    fun erasedDataWarnsOnceTheJobSucceeds() {
        val (hub, store) = store()
        show { KeptSheetScreen(hub, store, "weather", install = {}, close = {}) }
        compose.onNode(hasSetTextAction()).performTextInput("weather")
        compose.onNodeWithText(context.getString(R.string.admin_kept_wipe_button)).performClick()
        compose.waitForIdle()
        assertEquals(emptyList<HapticFeedbackType>(), played)

        time = time.plusSeconds(60)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals(listOf(HapticFeedbackType.LongPress), played)
    }

    private fun store(): Pair<ActiveHub, AdminStore> {
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        model.start()
        shadowOf(Looper.getMainLooper()).idle()
        val hub = model.active!!
        val store = AdminStore(hub)
        runBlocking { store.refreshAll() }
        return hub to store
    }

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CompositionLocalProvider(LocalHapticFeedback provides haptics) {
                FamilyHubTheme(darkTheme = false) { content() }
            }
        }
        compose.waitForIdle()
    }
}
