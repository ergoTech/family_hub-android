package familyhub.app.ui.admin

import familyhub.app.ui.offTheBar
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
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
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleVisibility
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
import org.robolectric.shadows.ShadowToast
import java.time.Instant

/**
 * A6–A9 through the whole app on a `FakeHub`: remove a module with its data kept or erased, set its secrets and its
 * visibility, stop it, and open its repository. The iPhone app has no UI test of these: they are Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1600dp-xhdpi")
class ModulePageTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Volatile
    private var clock: Instant = Instant.parse("2026-12-12T12:00:00Z")

    private val removals = mutableListOf<Pair<String, ModuleDataChoice>>()
    private val savedSecrets = mutableListOf<Map<String, String>>()
    private val savedVisibility = mutableListOf<ModuleVisibility>()
    private val opened = mutableListOf<String>()
    private var refuseRemoval = false

    /** Names the manifest of «photos» declares: the seed's modules declare none. */
    private var declared = emptyList<String>()

    private val fake = FakeHub(stepUpFresh = true, now = { clock })
    private val env = FakeAppEnvironment(
        listOf(fake),
        language = { "en" },
        client = { hub ->
            object : HubApi by hub {
                override suspend fun adminModules(): List<AdminModule> =
                    hub.adminModules().map { if (it.id == "photos") it.copy(secrets = declared) else it }

                override suspend fun removeModule(id: String, data: ModuleDataChoice, confirm: String?): DeployerJob? {
                    removals += id to data
                    if (refuseRemoval) throw HubError(HubErrorCode.Conflict, 409, "a job is running for this module")
                    return hub.removeModule(id, data, confirm)
                }

                override suspend fun setSecrets(moduleId: String, values: Map<String, String>) {
                    savedSecrets += values
                    hub.setSecrets(moduleId, values)
                }

                override suspend fun setVisibility(moduleId: String, visibility: ModuleVisibility): AdminModule {
                    savedVisibility += visibility
                    return hub.setVisibility(moduleId, visibility)
                }
            }
        },
    )
    private val model = AppModel(env, scope)

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun open(module: String) {
        val uris = object : UriHandler {
            override fun openUri(uri: String) {
                opened += uri
            }
        }
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uris) { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_admin)).performClick()
        compose.waitForIdle()
        compose.onNode(offTheBar(module)).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun tap(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun tapSheetButton() {
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).performClick()
        compose.waitForIdle()
    }

    /** As in `DeployScreenTest`: a job is read every second by a clock that only moves here. */
    private fun advance(millis: Long) {
        compose.waitForIdle()
        compose.mainClock.advanceTimeBy(millis)
        compose.waitForIdle()
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private fun installed(id: String) = runBlocking { fake.adminModules() }.any { it.id == id }

    private fun kept(id: String) = runBlocking { fake.keptModules() }.any { it.id == id }

    /** Picks the choice in A9, removes, and lets the job end. */
    private fun removeSchool(@StringRes choice: Int) {
        open(SCHOOL)
        tap(text(R.string.module_remove, SCHOOL))
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertIsNotEnabled()
        compose.onNodeWithText(text(choice)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(choice)).assertIsSelected()
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertIsEnabled()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).performClick()
        advance(1_000)
        compose.onNodeWithText(text(R.string.job_title_remove, "“$SCHOOL”")).assertExists()

        clock = clock.plusSeconds(60)
        advance(1_100)
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    @Test
    fun aModuleRemovedWithItsDataKeptIsListedAmongTheKeptOnes() {
        removeSchool(R.string.module_remove_keep)

        assertEquals(listOf("school" to ModuleDataChoice.Keep), removals)
        assertFalse(installed("school"))
        assertTrue(kept("school"))
        // The page is gone: A1 again, with the module under the kept ones, and the removal is said.
        compose.onNodeWithText(text(R.string.admin_families)).assertExists()
        compose.onNodeWithText("school").performScrollTo().assertExists()
        compose.onNode(offTheBar(SCHOOL)).assertDoesNotExist()
        assertEquals(text(R.string.module_removed, "“$SCHOOL”"), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun aModuleRemovedWithItsDataErasedLeavesNothing() {
        removeSchool(R.string.module_remove_wipe)

        assertEquals(listOf("school" to ModuleDataChoice.Wipe), removals)
        assertFalse(installed("school"))
        assertFalse(kept("school"))
        compose.onNodeWithText(text(R.string.admin_families)).assertExists()
        compose.onNodeWithText("school").assertDoesNotExist()
    }

    @Test
    fun theRemoveButtonNamesTheChoiceAndAClosedSheetRemovesNothing() {
        open(SCHOOL)
        tap(text(R.string.module_remove, SCHOOL))
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertTextContains(text(R.string.module_remove_button))
        compose.onNodeWithText(text(R.string.module_remove_wipe)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertTextContains(text(R.string.module_remove_button_wipe))

        compose.onNodeWithContentDescription(text(R.string.common_close)).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertDoesNotExist()
        // The choice is forgotten with the sheet.
        tap(text(R.string.module_remove, SCHOOL))
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertIsNotEnabled()
        assertTrue(removals.isEmpty())
        assertTrue(installed("school"))
    }

    @Test
    fun aRefusedRemovalSaysWhyAndKeepsThePage() {
        refuseRemoval = true
        open(SCHOOL)
        tap(text(R.string.module_remove, SCHOOL))
        compose.onNodeWithText(text(R.string.module_remove_keep)).performClick()
        compose.waitForIdle()
        tapSheetButton()

        compose.onNodeWithText(text(R.string.error_title)).assertExists()
        compose.onNodeWithText(text(R.string.common_ok)).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.module_source)).assertExists()
        assertTrue(installed("school"))
    }

    @Test
    fun aModuleWithoutDeclaredSecretsTakesANamedOneByTheRule() {
        open(SCHOOL)
        tap(text(R.string.module_secrets))

        compose.onNodeWithTag(SECRET_NAME_TAG).performTextInput("hub_kek")
        compose.onNodeWithTag(SECRET_VALUE_TAG).performTextInput("value")
        tapSheetButton()
        compose.onNodeWithText(text(R.string.secrets_name_invalid)).assertExists()
        assertTrue(savedSecrets.isEmpty())

        // Typed in small letters, taken in capitals.
        compose.onNodeWithTag(SECRET_NAME_TAG).performTextInput("_2")
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.secrets_name_invalid)).assertDoesNotExist()
        tapSheetButton()
        assertEquals(listOf(mapOf("HUB_KEK_2" to "value")), savedSecrets)
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertDoesNotExist()
        compose.onNodeWithText(text(R.string.secrets_saved)).assertExists()
    }

    @Test
    fun onlyTheFilledSecretsAreSent() {
        declared = listOf("CAPTCHA_KEY", "SMTP_PASS")
        open(PHOTOS)
        tap(text(R.string.module_secrets))
        compose.onNodeWithText("SMTP_PASS").performTextInput("hunter2")
        tapSheetButton()
        assertEquals(listOf(mapOf("SMTP_PASS" to "hunter2")), savedSecrets)

        // Nothing typed, nothing to save.
        tap(text(R.string.module_secrets))
        tapSheetButton()
        compose.onNodeWithTag(MODULE_SHEET_BUTTON_TAG).assertDoesNotExist()
        assertEquals(1, savedSecrets.size)
    }

    @Test
    fun theFamiliesPickedForAModuleAreSaved() {
        open(PHOTOS)
        tap(text(R.string.module_visibility))
        compose.onNodeWithText(text(R.string.module_visibility_all)).assertIsOff()
        compose.onNodeWithText("Our Family").assertIsOn()
        compose.onNodeWithText("Kowalski Family").performClick()
        compose.waitForIdle()
        tapSheetButton()

        assertEquals(2, savedVisibility.single().accounts.size)
        assertFalse(savedVisibility.single().all)
        compose.onNodeWithText(context.resources.getQuantityString(R.plurals.module_visibility_some, 2, 2)).assertExists()
        compose.onNodeWithText(text(R.string.common_saved)).assertExists()
    }

    @Test
    fun aStopIsConfirmedAndShowsItsJob() {
        open(SCHOOL)
        compose.onNodeWithText(text(R.string.module_start)).assertDoesNotExist()
        tap(text(R.string.module_stop))
        compose.onNodeWithText(text(R.string.module_stop_confirm, "“$SCHOOL”")).assertExists()
        compose.mainClock.autoAdvance = false
        // The dialog's button is the last «Stop» on the screen.
        compose.onAllNodesWithText(text(R.string.module_stop))[1].performClick()
        advance(1_000)
        compose.onNodeWithText(text(R.string.job_title_stop, "“$SCHOOL”")).assertExists()

        clock = clock.plusSeconds(60)
        advance(1_100)
        compose.onNodeWithText(text(R.string.common_done)).performClick()
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.module_state_stopped)).assertExists()
        compose.onNodeWithText(text(R.string.module_start)).assertExists()
    }

    @Test
    fun theRepositoryAndWhatsNewOpenInTheBrowser() {
        open(SCHOOL)
        tap("github.com/example/school-module")
        tap(text(R.string.module_update_news))

        assertEquals(
            listOf("https://github.com/example/school-module", "https://github.com/example/school-module/releases/tag/v1.5.0"),
            opened,
        )
    }

    private companion object {
        const val SCHOOL = "Diary"
        const val PHOTOS = "Photo Album"
    }
}
