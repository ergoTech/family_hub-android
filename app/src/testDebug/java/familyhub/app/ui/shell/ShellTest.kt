package familyhub.app.ui.shell

import android.content.Context
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.Badges
import familyhub.app.model.ScriptedEnvironment
import familyhub.app.model.ScriptedHub
import familyhub.app.model.ModuleTab
import familyhub.app.model.Person
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** The tab bar on a fake hub: who sees which tabs, the badges, and where the selection goes. */
@RunWith(RobolectricTestRunner::class)
class ShellTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()

    @After
    fun tearDown() = scope.cancel()

    // The tests below have one module tab, as the reference's default fake hub (its school diary).

    @Test
    fun aFamilyMemberSeesThreeTabs() {
        show(ScriptedHub(person = MEMBER, moduleTabs = listOf(SCHOOL)))

        tabs().assertCountEquals(3)
        tab(SCHOOL.label).assertExists()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).assertExists()
        compose.onNodeWithText(text(R.string.tab_account)).assertExists()
        compose.onNodeWithText(text(R.string.tab_admin)).assertDoesNotExist()
    }

    @Test
    fun theSuperadminSeesFourTabs() {
        show(ScriptedHub(person = SUPERADMIN, moduleTabs = listOf(SCHOOL)))

        tabs().assertCountEquals(4)
        compose.onNodeWithText(text(R.string.tab_admin)).assertExists()
    }

    @Test
    fun withoutModuleTabsTheAppOpensOnServices() {
        show(ScriptedHub(person = MEMBER))

        tabs().assertCountEquals(2)
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).assertIsSelected()
    }

    @Test
    fun losingTheSuperadminRoleMovesTheSelectionToServices() {
        val hub = ScriptedHub(person = SUPERADMIN, moduleTabs = listOf(SCHOOL))
        val model = show(hub)
        compose.onNodeWithText(text(R.string.tab_admin)).performClick()
        // The tab, not the Admin screen's own title.
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(text(R.string.tab_admin)))
            .assertIsSelected()

        hub.person = MEMBER
        refresh(model)

        assertEquals(AppTab.Services, model.tab)
        tabs().assertCountEquals(3)
        compose.onNodeWithText(text(R.string.tab_admin)).assertDoesNotExist()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).assertIsSelected()
    }

    @Test
    fun theSuperadminsRoleIsReadAgainOnTheTimer() {
        val hub = ScriptedHub(person = SUPERADMIN, moduleTabs = listOf(SCHOOL))
        val model = show(hub)
        compose.onNodeWithText(text(R.string.tab_admin)).performClick()

        hub.person = MEMBER
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(AppModel.BADGE_INTERVAL_MS))
        compose.waitForIdle()

        assertEquals(AppTab.Services, model.tab)
        compose.onNodeWithText(text(R.string.tab_admin)).assertDoesNotExist()
    }

    @Test
    fun theBadgesShowTheirCounts() {
        show(ScriptedHub(person = SUPERADMIN, badges = Badges(services = 2, admin = 5)))

        compose.onNodeWithText("2", useUnmergedTree = true).assertExists()
        compose.onNodeWithText("5", useUnmergedTree = true).assertExists()
    }

    @Test
    fun aMemberGetsNoAdminBadge() {
        val model = show(ScriptedHub(person = MEMBER, badges = Badges(services = 0, admin = 5)))

        assertEquals(0, model.active!!.badges.admin)
        compose.onAllNodesWithText("5", useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun pinnedModulesComeFirstAndTheAppOpensOnTheLeftmost() {
        show(ScriptedHub(person = MEMBER, moduleTabs = listOf(ModuleTab("tasks", "Tasks"), ModuleTab("menu", "Menu"))))

        tabs().assertCountEquals(4)
        tab("Tasks").assertIsSelected()
    }

    @Test
    fun aTabWhoseModuleWentAwayLeavesForTheLeftmost() {
        val hub = ScriptedHub(person = MEMBER, moduleTabs = listOf(ModuleTab("tasks", "Tasks"), ModuleTab("menu", "Menu")))
        val model = show(hub)
        tab("Menu").performClick()

        hub.moduleTabs = listOf(ModuleTab("tasks", "Tasks"))
        refresh(model)

        tab("Menu").assertDoesNotExist()
        tab("Tasks").assertIsSelected()
    }

    @Test
    fun theLaunchRuleAppliesOnce() {
        val hub = ScriptedHub(person = MEMBER, moduleTabs = listOf(ModuleTab("tasks", "Tasks")))
        val model = show(hub)
        compose.onNodeWithText(text(R.string.tab_account)).performClick()

        refresh(model)

        compose.onNodeWithText(text(R.string.tab_account)).assertIsSelected()
    }

    /** Android: back on another tab goes to the leftmost one first; iOS has no back there. */
    @Test
    fun backOnAnotherTabGoesToTheLeftmost() {
        val model = show(ScriptedHub(person = MEMBER, moduleTabs = listOf(SCHOOL)))
        compose.onNodeWithText(text(R.string.tab_account)).performClick()
        compose.waitForIdle()

        Espresso.pressBackUnconditionally()
        compose.waitForIdle()

        tab(SCHOOL.label).assertIsSelected()
        assertEquals(model.leftmostTab, model.tab)
    }

    private fun show(hub: ScriptedHub): AppModel {
        val model = AppModel(ScriptedEnvironment(hub), scope)
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        return model
    }

    private fun refresh(model: AppModel) {
        compose.runOnUiThread { scope.launch { model.active!!.refresh() } }
        compose.waitForIdle()
    }

    /** The tab bar's tab named [label]: a module's screen has its title of the same words. */
    private fun tab(label: String) =
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label))

    private fun tabs() = compose.onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

    private fun text(@StringRes id: Int) = ApplicationProvider.getApplicationContext<Context>().getString(id)

    private companion object {
        val MEMBER = Person(name = "Bob", superadmin = false)
        val SUPERADMIN = Person(name = "Alice", superadmin = true)
        val SCHOOL = ModuleTab("school", "School")
    }
}
