package familyhub.app.ui.admin

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.model.quoted
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.hubkit.models.RecoveryState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.util.Locale

/**
 * A2, A3 and A4 through the whole app on a `FakeHub`: a family created with its owner's link, deleted with its name
 * typed, and the kept data of a module erased with the job that does it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1400dp-xhdpi")
class AdminFamiliesTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** The fake hub's clock, moved by the test so that a job ends when it says. */
    @Volatile
    private var time: Instant = Instant.now()

    /** The seeded person has no key on this device to step up with; the step-up of each write is `AdminStoreTest`'s. */
    private val fake = FakeHub(now = { time }, stepUpFresh = true)

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun open() {
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        tap(text(R.string.tab_admin))
    }

    private fun tap(label: String) {
        compose.onNodeWithText(label).performClick()
        compose.waitForIdle()
    }

    private fun type(label: String, value: String) {
        compose.onNode(hasSetTextAction() and hasText(label)).performTextInput(value)
        compose.waitForIdle()
    }

    private fun families() = runBlocking { fake.adminAccounts() }.map { it.name }

    @Test
    fun aFamilyIsCreatedAndItsOwnersLinkShown() {
        open()
        tap(text(R.string.admin_family_create))

        tap(text(R.string.admin_family_create_button))
        compose.onAllNodesWithText(text(R.string.form_required), useUnmergedTree = true).assertCountEquals(2)
        assertEquals(3, families().size)

        type(text(R.string.admin_family_name), "Rivera")
        type(text(R.string.admin_family_owner), "Dana")
        tap(text(R.string.admin_family_create_button))

        compose.onNodeWithText(text(R.string.admin_family_created, quoted("Rivera", Locale.ENGLISH), "Dana")).assertExists()
        compose.onNodeWithContentDescription(text(R.string.invite_qr)).assertExists()
        // The link breaks after each «/» (a zero-width space), so only its last part is one piece.
        compose.onNodeWithText("join#t=", substring = true, useUnmergedTree = true).assertExists()
        compose.onNodeWithContentDescription(text(R.string.ios_back)).assertDoesNotExist()
        assertEquals(4, families().size)

        // The link is never made again, so «back» does not leave it.
        Espresso.pressBackUnconditionally()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.invite_qr)).assertExists()
        // Nor does a tap on the tab the page is in.
        compose.onNode(hasText(text(R.string.tab_admin)) and isSelectable()).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription(text(R.string.invite_qr)).assertExists()

        tap(text(R.string.common_done))
        compose.onNodeWithText("Rivera").assertExists()
    }

    @Test
    fun aFamilyIsDeletedOnlyOnceItsNameIsTyped() {
        open()
        tap("Nowak Family")
        val delete = text(R.string.admin_family_delete)
        compose.onNodeWithText(delete).performScrollTo().assertIsNotEnabled()

        type(text(R.string.admin_family_name), "Nowak")
        compose.onNodeWithText(delete).assertIsNotEnabled()

        type(text(R.string.admin_family_name), " Family")
        compose.onNodeWithText(delete).assertIsEnabled()
        tap(delete)

        assertFalse("Nowak Family" in families())
        compose.onNodeWithText(text(R.string.admin_families)).assertExists()
        compose.onNodeWithText("Nowak Family").assertDoesNotExist()
        compose.onNodeWithText(text(R.string.admin_family_deleted, quoted("Nowak Family", Locale.ENGLISH))).assertExists()
    }

    @Test
    fun anOwnersRecoveryLinkIsMadeAndRevoked() {
        val family = runBlocking { fake.adminAccounts() }.first { !it.owners.isNullOrEmpty() && it.name != "Our Family" }
        val owner = family.owners!!.first()
        fun live() = runBlocking { fake.adminAccounts() }.first { it.id == family.id }.owners!!.first().recovery
        open()
        tap(family.name)

        tap(owner.name)
        tap(text(R.string.recovery_create))
        assertEquals(true, (live() as RecoveryState.Allowed).link != null)
        tap(text(R.string.common_done))

        // A3 again, which read the families anew and offers to revoke.
        compose.onNodeWithContentDescription(text(R.string.recovery_revoke_label, owner.name)).performClick()
        compose.waitForIdle()
        tap(text(R.string.recovery_revoke))

        assertEquals(RecoveryState.Allowed(null), live())
        compose.onNodeWithText(text(R.string.recovery_revoked)).assertExists()
    }

    @Test
    fun theViewersOwnFamilyIsNotDeletedFromHere() {
        open()
        tap("Our Family")

        compose.onNodeWithText(text(R.string.admin_family_own)).assertExists()
        compose.onNodeWithText(text(R.string.admin_family_delete)).assertDoesNotExist()
    }

    @Test
    fun theKeptDataIsErasedWithTheModulesIdTyped() {
        open()
        compose.onNodeWithText("weather").performScrollTo()
        tap("weather")
        val wipe = text(R.string.admin_kept_wipe_button)
        compose.onNodeWithText(wipe).assertIsNotEnabled()

        compose.onNode(hasSetTextAction()).performTextInput("weather")
        compose.waitForIdle()
        compose.onNodeWithText(wipe).assertIsEnabled()
        tap(wipe)
        compose.onNodeWithText(text(R.string.job_step_wipe)).assertExists()
        compose.onNodeWithText(text(R.string.common_done)).assertDoesNotExist()

        time = time.plusSeconds(60)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.job_done_wipe, quoted("weather", Locale.ENGLISH))).assertExists()

        tap(text(R.string.common_done))
        compose.onNodeWithText(text(R.string.admin_families)).assertExists()
        compose.onNodeWithText(text(R.string.admin_kept)).assertDoesNotExist()
    }
}
