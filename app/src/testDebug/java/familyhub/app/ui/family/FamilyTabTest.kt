package familyhub.app.ui.family

import android.app.Application
import android.content.Context
import android.provider.Settings
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.app.appearance.AppearanceSetting
import familyhub.app.appearance.AppearanceStore
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.HubState
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The Family tab through the whole app on a `FakeHub`: who sees which rows, revoking an invite, the language row on both
 * sides of Android 13, the appearance page, «Sign out». The iPhone app's UI tests have no Family case: these are
 * Android's own.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class FamilyTabTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    @After
    fun tearDown() {
        scope.cancel()
        AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.getEmptyLocaleList())
    }

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun open(
        scenario: Scenario = Scenario.Default,
        conditions: FakeHub.Conditions = FakeHub.Conditions(),
        prepare: (FakeHub) -> Unit = {},
    ): AppModel {
        val fake = FakeHub(scenario, conditions).also(prepare)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()
        return model
    }

    private fun tap(label: String) {
        compose.onNodeWithText(label).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun assertShown(label: String) {
        compose.onNodeWithText(label).assertExists()
    }

    private fun assertAbsent(label: String) {
        compose.onNodeWithText(label).assertDoesNotExist()
    }

    @Test
    fun anOwnerSeesThePeopleTheInviteAndTheOwnersRows() {
        open()

        assertShown(text(R.string.account_member_you, "Алиса"))
        assertShown("Боб")
        assertShown("Бабушка")
        assertShown(text(R.string.account_invite))
        assertShown(text(R.string.account_delete))
        assertShown(text(R.string.audit_account_title))
        assertShown(text(R.string.push_title))
        assertShown(text(R.string.account_people_footer_recovery))
        // The counts of the two sign-in rows.
        assertShown("3")
        assertShown("2")
    }

    @Test
    fun aMemberSeesTheListAndNothingToManage() {
        open(Scenario.Member)

        assertShown(text(R.string.account_member_you, "Боб"))
        assertShown("Алиса")
        assertAbsent("Бабушка")
        assertAbsent(text(R.string.account_invite))
        assertAbsent(text(R.string.account_delete))
        assertAbsent(text(R.string.account_people_footer_recovery))
        assertShown(text(R.string.audit_mine_title))
        assertAbsent(text(R.string.audit_account_title))
    }

    @Test
    fun theNotificationsRowIsThereOnlyForAHubWithPushes() {
        open(conditions = FakeHub.Conditions(pushOff = true))

        assertAbsent(text(R.string.push_title))
        assertShown(text(R.string.passkeys_title))
    }

    @Test
    fun theNotificationsRowOpensItsPage() {
        open()

        tap(text(R.string.push_title))

        // Its own page (T5.3): the honest note that this phone gets no notifications or calls yet.
        assertShown(text(R.string.android_notify_later))
    }

    @Test
    fun aRecoveryLinkMadeForThePersonShowsItsBanner() {
        open(Scenario.Member) { it.issueRecoveryLink("per_bob", "per_alice") }

        compose.onNodeWithText("Алиса created a link", substring = true).assertExists()
    }

    @Test
    fun revokingAnInviteAsksFirstAndTakesItAway() {
        val model = open()

        tap("Бабушка")
        assertShown(text(R.string.account_invite_revoke_confirm, "Бабушка"))
        compose.onNodeWithText(text(R.string.common_cancel)).performClick()
        compose.waitForIdle()
        assertShown("Бабушка")

        tap("Бабушка")
        compose.onNodeWithText(text(R.string.account_invite_revoke)).performClick()
        compose.waitForIdle()

        assertAbsent("Бабушка")
        assertShown(text(R.string.account_invite_revoked))
        assertEquals(HubState.Ready, model.active?.state)
    }

    @Test
    fun signingOutShowsTheHubsSignIn() {
        val model = open()

        tap(text(R.string.account_logout))

        assertTrue(model.active?.state is HubState.SignedOut)
    }

    @Test
    fun theAppearancePageSavesTheChoiceAndTheRowNamesIt() {
        open()
        runBlocking { AppearanceStore(context).setAppearance(AppearanceSetting.SYSTEM) }

        tap(text(R.string.appearance_title))
        // The page is a short list: nothing to scroll.
        compose.onNodeWithText(text(R.string.appearance_dark)).performClick()
        // The write goes to disk on the store's own thread. This read has been seen to hang the whole run while the write
        // was under way (the cause is not established): give up and try again.
        compose.waitUntil(timeoutMillis = 5_000) {
            runBlocking { withTimeoutOrNull(200) { AppearanceStore(context).appearance.first() } } == AppearanceSetting.DARK
        }
        compose.waitForIdle()

        // Back on the root, the row names the choice.
        compose.onNodeWithContentDescription(text(R.string.ios_back)).performClick()
        // The row reads the saved choice off this thread, so it is waited for.
        compose.waitUntil(timeoutMillis = 5_000) {
            compose.onAllNodesWithText(text(R.string.appearance_dark)).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(text(R.string.appearance_dark)).assertIsDisplayed()
    }

    @Test
    fun onAndroid13TheLanguageRowOpensTheSystemsScreenForTheApp() {
        open()
        assertShown(text(R.string.ios_language_footer))

        tap(text(R.string.language_title))

        val started = shadowOf(context as Application).nextStartedActivity
        assertEquals(Settings.ACTION_APP_LOCALE_SETTINGS, started.action)
        assertEquals("package:${context.packageName}", started.dataString)
    }

    @Config(sdk = [30], qualifiers = "w360dp-h1400dp-xhdpi")
    @Test
    fun onAndroid12AndOlderTheLanguageRowOpensTheAppsOwnList() {
        open()
        // There is no system screen to name: no footer about it.
        assertAbsent(text(R.string.ios_language_footer))

        tap(text(R.string.language_title))

        assertEquals(null, shadowOf(context as Application).nextStartedActivity)
        // «Match system» and the languages the resource folders have, each in its own name.
        compose.onNodeWithText("Українська").assertExists()
        compose.onNodeWithText("Deutsch").assertExists()
        compose.onNodeWithText("Português (Brasil)").assertExists()
        assertFalse(AppLanguage.tags(context).any { it.startsWith("ru") })

        compose.onNodeWithText("Українська").performClick()
        compose.waitForIdle()

        assertEquals("uk", AppCompatDelegate.getApplicationLocales().toLanguageTags())
    }

    @Test
    fun theAppsLanguagesAreTheResourceFolders() {
        val tags = AppLanguage.tags(context)

        assertEquals(
            setOf("en", "uk", "de", "pl", "es", "fr", "it", "pt-BR", "nl", "tr", "ar", "zh-Hans", "zh-Hant"),
            tags.toSet(),
        )
        assertEquals(13, tags.size)
    }
}
