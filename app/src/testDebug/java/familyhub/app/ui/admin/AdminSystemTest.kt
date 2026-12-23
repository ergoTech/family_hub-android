package familyhub.app.ui.admin

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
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
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.TelegramSettings
import familyhub.hubkit.models.TelegramUpdate
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * A11 to A13 through the whole app on a `FakeHub`: the Telegram test message and its error, the settings form, the
 * watch switches, the allowlist and the hub log. The iPhone app has no UI test of these pages: these are Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class AdminSystemTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** What the app sent to the hub, and what the hub does with a test message. */
    private class Sent {
        var tests = 0
        var testError: HubError? = null
        val updates = mutableListOf<TelegramUpdate>()
    }

    private val sent = Sent()

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** The app on the Admin tab, with [row] of the «System» section open. */
    private fun open(@StringRes row: Int, scenario: Scenario = Scenario.Trouble) {
        // A fresh step-up: the writes of these pages ask for none.
        val fake = FakeHub(scenario, stepUpFresh = true)
        val env = FakeAppEnvironment(
            listOf(fake),
            language = { "en" },
            client = { hub ->
                object : HubApi by hub {
                    override suspend fun testTelegram() {
                        sent.tests++
                        sent.testError?.let { throw it }
                        hub.testTelegram()
                    }

                    override suspend fun updateTelegramSettings(update: TelegramUpdate): TelegramSettings =
                        hub.updateTelegramSettings(update).also { sent.updates += update }
                }
            },
        )
        val model = AppModel(env, scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        click(text(R.string.tab_admin))
        compose.onNodeWithText(text(row)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun click(label: String) {
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun testButton() = compose.onNodeWithText(text(R.string.alerts_telegram_test))

    @Test
    fun theTestMessageIsSentAndSaidSo() {
        open(R.string.alerts_title)

        compose.onNodeWithText("-1001234567890").assertExists()
        testButton().assertIsEnabled()
        click(text(R.string.alerts_telegram_test))

        assertEquals(1, sent.tests)
        compose.onNodeWithText(text(R.string.alerts_telegram_test_sent)).assertExists()
        compose.onNodeWithText(text(R.string.error_title)).assertDoesNotExist()
    }

    @Test
    fun aRefusedTestMessageShowsTheError() {
        sent.testError = HubError(HubErrorCode.Upstream, status = 502)
        open(R.string.alerts_title)

        click(text(R.string.alerts_telegram_test))

        compose.onNodeWithText(text(R.string.error_title)).assertExists()
        compose.onNodeWithText(text(R.string.error_upstream)).assertExists()
        compose.onNodeWithText(text(R.string.alerts_telegram_test_sent)).assertDoesNotExist()
        click(text(R.string.common_ok))
        compose.onNodeWithText(text(R.string.error_title)).assertDoesNotExist()
        testButton().assertIsEnabled()
    }

    @Test
    fun withoutSettingsNoTestMessageCanBeSentUntilTheFormIsSaved() {
        open(R.string.alerts_title, Scenario.Default)

        compose.onNodeWithText(text(R.string.alerts_telegram_off)).assertExists()
        testButton().assertIsNotEnabled()
        // The row is found by the words under its title: the header says the same "Telegram" as the title.
        compose.onNode(hasText(text(R.string.alerts_telegram_off))).performClick()
        compose.waitForIdle()

        compose.onNode(hasSetTextAction() and hasText(text(R.string.telegram_chat))).performTextInput("-42")
        compose.onNode(hasSetTextAction() and hasText(text(R.string.telegram_token)))
            .performTextInput("123456:AAEhBOweik6ad9r_QJ7sxUbq1-abcdefghij")
        click(text(R.string.common_save))

        assertEquals("-42", sent.updates.single().chatId)
        assertEquals("123456:AAEhBOweik6ad9r_QJ7sxUbq1-abcdefghij", sent.updates.single().token)
        compose.onNodeWithText(text(R.string.telegram_saved)).assertExists()
        compose.onNodeWithText("-42").assertExists()
        testButton().assertIsEnabled()
    }

    @Test
    fun anUntouchedTokenFieldKeepsTheHubsToken() {
        open(R.string.alerts_title)

        compose.onNodeWithText("-1001234567890").performClick()
        compose.waitForIdle()
        click(text(R.string.common_save))

        assertEquals("-1001234567890", sent.updates.single().chatId)
        // No token in the request: an empty one would be a different thing to the hub.
        assertNull(sent.updates.single().token)
        testButton().assertIsEnabled()
    }

    @Test
    fun aRefusedSettingStaysInTheForm() {
        open(R.string.alerts_title)

        compose.onNodeWithText("-1001234567890").performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction() and hasText(text(R.string.telegram_token))).performTextInput("not a token")
        click(text(R.string.common_save))

        compose.onNodeWithText(text(R.string.error_invalid)).assertExists()
        compose.onNodeWithText(text(R.string.telegram_text)).assertExists()
    }

    @Test
    fun aWatchSwitchSavesTheWatchedModules() {
        open(R.string.alerts_title)

        val school = compose.onNode(isToggleable() and hasText("Школьный дневник"))
        school.assertIsOn()
        school.performClick()
        compose.waitForIdle()

        assertEquals(emptyList<String>(), sent.updates.single().watched)
        school.assertIsOff()
    }

    @Test
    fun theActiveAlertOpensItsModule() {
        open(R.string.alerts_title)

        compose.onNodeWithText(text(R.string.alerts_footer)).assertExists()
        // The same module has a switch above: the alert's row is the one that is not toggleable.
        compose.onNode(hasText("Школьный дневник") and hasClickAction() and !isToggleable()).performScrollTo().performClick()
        compose.waitForIdle()

        // The module's page is T4.4's: until then a page under the module's name.
        compose.onNodeWithText(text(R.string.ios_placeholder_text)).assertExists()
        compose.onNodeWithText("Школьный дневник").assertExists()
    }

    @Test
    fun theAllowlistShowsTheRepositoriesAndHowToChangeIt() {
        open(R.string.allowlist_title)

        compose.onNodeWithText("github.com/example/school-module").assertExists()
        compose.onAllNodesWithText("stable", useUnmergedTree = true).assertCountEquals(2)
        compose.onNodeWithText("docker compose exec deployer", substring = true).assertExists()
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.admin_families)).assertExists()
    }

    @Test
    fun theHubLogOpens() {
        open(R.string.audit_admin_title)

        compose.onNodeWithText(text(R.string.audit_admin_title)).assertExists()
        compose.onNodeWithText(text(R.string.admin_families)).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.ios_placeholder_text)).assertDoesNotExist()
    }
}
