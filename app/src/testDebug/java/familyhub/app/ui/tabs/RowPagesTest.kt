package familyhub.app.ui.tabs

import android.content.Context
import android.os.Looper
import androidx.annotation.StringRes
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.AppTab
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.tabs.TabActionRequest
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The pages of rows and sections on screen, through the whole app on a `FakeHub`: the cases of
 * `PeoplePagesUITests.swift` (the school diary as the people-and-pages sample) and `TabPolishUITests.swift` (the demo's
 * vault) of `fh:ios/FamilyHubUITests/`, family-hub v1.17.1, and what Android adds: back, a rotation, the process's death.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1800dp-xhdpi")
class RowPagesTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val restoration = StateRestorationTester(compose)
    private lateinit var fake: FakeHub
    private lateinit var model: AppModel

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    private fun open(hub: FakeHub) {
        fake = hub
        model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }), scope)
        restoration.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
    }

    private fun openDiary(conditions: FakeHub.Conditions = FakeHub.Conditions()) {
        open(FakeHub(conditions = conditions, stepUpFresh = true).apply { offerPeoplePages() })
        settleUntil(hasTestTag("row.today.t1"))
    }

    private fun openVault() {
        open(FakeHub(Scenario.Demo, origin = FakeHub.DEMO_ORIGIN, stepUpFresh = true).apply { runBlocking { setTabPin("passwords", true) } })
        compose.runOnUiThread { model.tab = AppTab.Module("passwords") }
        settleUntil(hasTestTag("row.logins.l1"))
    }

    private fun shown(matcher: SemanticsMatcher) = compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    /** Frames, with the looper let go, until [done] (at most five seconds): the hub answers off the UI thread. */
    private fun settle(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return compose.waitForIdle()
            Thread.sleep(20)
        }
        throw AssertionError("$what never happened. On screen:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun settleUntil(matcher: SemanticsMatcher) = settle(matcher.description) { shown(matcher) }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun openPage() {
        openDiary()
        tap("row.today.t1")
        settleUntil(hasTestTag("page.title"))
    }

    // The list

    @Test
    fun theListNamesItsPeopleAndHasAMenuButtonOnlyWhereARowHasNoOtherWayIn() {
        openDiary()

        assertFalse("a row with a page", shown(hasTestTag("rowActions.today.t1")))
        assertTrue("a row with actions and no page", shown(hasTestTag("rowActions.today.t3")))
        // The header's round button says its title.
        compose.onNodeWithTag("docAction.add").assertExists()
        compose.onNodeWithContentDescription("New task").assertExists()
        val row = compose.onNodeWithTag("row.today.t1").fetchSemanticsNode().config
        assertEquals(listOf("For You and Bella"), row[SemanticsProperties.ContentDescription])
        assertEquals("the emoji is decoration", listOf("Check Bella's homework", "21:15"), row[SemanticsProperties.Text].map { it.text })
        assertEquals(text(R.string.ios_tabs_row_page_hint), row[SemanticsActions.OnClick].label)
        assertEquals(text(R.string.ios_tabs_row_more), row[SemanticsActions.OnLongClick].label)
        assertEquals(listOf("Done", "Delete"), row[SemanticsActions.CustomActions].map { it.label })
        // Three people and more are a count on screen, and names for a screen reader.
        compose.onNodeWithTag("row.later.t4").performScrollTo()
        val many = compose.onNodeWithTag("row.later.t4").fetchSemanticsNode().config
        assertEquals(listOf("For Bella, Carlos, and Dana"), many[SemanticsProperties.ContentDescription])
    }

    @Test
    fun theMenuButtonAndATapOnTheRowOpenTheSameMenu() {
        openDiary()
        compose.onNodeWithContentDescription("${text(R.string.ios_tabs_row_more)}, Water the plants").assertExists()

        for (tag in listOf("rowActions.today.t3", "row.today.t3")) {
            tap(tag)
            compose.onNode(hasText("Done") and hasAnyAncestor(isPopup())).assertExists()
            Espresso.pressBackUnconditionally()
            compose.waitForIdle()
        }
        tap("rowActions.today.t3")
        compose.onNode(hasText("Done") and hasAnyAncestor(isPopup())).performClick()
        settle("the action") { fake.receivedTabActions() == listOf(TabActionRequest("today", "t3", "done")) }
        settle("the row leaves") { !shown(hasTestTag("row.today.t3")) }
    }

    @Test
    fun aRowWithAPageKeepsItsActionsUnderALongPress() {
        openDiary()
        compose.onNodeWithTag("row.today.t1").performTouchInput { longClick() }
        compose.waitForIdle()
        compose.onNodeWithText("Delete").assertExists()
        assertFalse(shown(hasTestTag("page.title")))
    }

    @Test
    fun anOlderHubsRowsHaveNoPages() {
        openDiary(FakeHub.Conditions(tabPages = false))
        // Without a page the row's actions need their visible way in.
        assertTrue(shown(hasTestTag("rowActions.today.t1")))
        tap("row.today.t1")
        assertFalse(shown(hasTestTag("page.title")))
        compose.onNode(hasText("Delete") and hasAnyAncestor(isPopup())).assertExists()
    }

    // A row's page

    @Test
    fun aTapOpensThePageAnActionRefreshesItAndADeletedRowGoesBackToTheList() {
        openPage()
        for (words in listOf("For whom", "Bella", "Repeat", "today, 21:15", "Delete task")) {
            assertTrue(words, shown(hasText(words)))
        }
        assertTrue("looking sends nothing", fake.receivedTabActions().isEmpty())

        tap("pageAction.snooze")
        settleUntil(hasText("snoozed"))
        settleUntil(hasText("Snoozed"))

        compose.onNodeWithTag("pageAction.delete").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Delete this task?").assertExists()
        assertEquals("nothing before the yes", 1, fake.receivedTabActions().size)
        compose.onNode(hasText("Delete task") and hasAnyAncestor(isDialog())).performClick()
        settleUntil(hasTestTag("row.today.t2"))
        assertFalse(shown(hasTestTag("page.title")) || shown(hasTestTag("row.today.t1")))
        settleUntil(hasText("Deleted"))
        assertEquals(TabActionRequest("today", "t1", "delete"), fake.receivedTabActions().last())
    }

    @Test
    fun editOpensTheFormAndSavingItChangesThePage() {
        openPage()
        tap("page.edit")
        settleUntil(hasTestTag("field.title"))
        compose.onNodeWithTag("people.people.carlos").performScrollTo().performClick()
        compose.onNodeWithTag("form.submit").performClick()
        settle("the form is sent") { fake.receivedForms().size == 1 }
        val sent = fake.receivedForms().single()
        assertEquals(TabActionRequest("today", "t1", "edit"), sent.request.opener)
        assertEquals("alice,bella,carlos", sent.request.values["people"])
        settle("the page names Carlos") { !shown(hasTestTag("form.submit")) && shown(hasText("Carlos")) }
        assertTrue(shown(hasTestTag("page.title")))
    }

    @Test
    fun backLeavesThePageForTheListAndThePageIsForgotten() {
        openPage()
        val key = rowPageKey("school", pushed = false, ModulePageLink.Row("today", "t1"))
        Espresso.pressBackUnconditionally()
        settleUntil(hasTestTag("row.today.t1"))
        assertFalse(shown(hasTestTag("page.title")))
        var made = false
        model.active!!.kept(key) { made = true; Any() }
        assertTrue("its model went with it", made)
        model.active!!.forget(key)
    }

    @Test
    fun aPageRestoredWithNothingKeptReadsItselfAgain() {
        openPage()
        restoreAsAfterTheProcessDied("school", pushed = false, ModulePageLink.Row("today", "t1"))
        settleUntil(hasTestTag("page.title"))
        tap("pageAction.done")
        settleUntil(hasTestTag("row.today.t2"))
        assertFalse(shown(hasTestTag("row.today.t1")))
    }

    /** The saved state comes back, the models do not. */
    private fun restoreAsAfterTheProcessDied(module: String, pushed: Boolean, link: ModulePageLink) {
        val hub = model.active!!
        (link as? ModulePageLink.Row)?.let { hub.forget(rowPageKey(module, pushed, it)) }
        hub.forget(moduleTabKey(module, pushed))
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
    }

    // The module's screen in Services

    @Test
    fun thePagesWorkOverTheModulesScreenInServicesToo() {
        open(
            FakeHub(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff), stepUpFresh = true)
                .apply { offerPeoplePages() },
        )
        compose.runOnUiThread { model.openModule("school") }
        settleUntil(hasTestTag("row.today.t1"))
        tap("row.today.t1")
        settleUntil(hasTestTag("page.title"))

        restoreAsAfterTheProcessDied("school", pushed = true, ModulePageLink.Row("today", "t1"))
        settleUntil(hasTestTag("page.title"))

        Espresso.pressBackUnconditionally()
        settleUntil(hasTestTag("row.today.t1"))
        Espresso.pressBackUnconditionally()
        settle("back in Services") { !shown(hasTestTag("row.today.t1")) }
        assertEquals(AppTab.Services, model.tab)
    }

    // A section's page

    @Test
    fun aFoldedSectionOpensItsOwnPageWithASearch() {
        openVault()
        assertTrue(shown(hasTestTag("row.logins.l4")))
        assertFalse("the fifth waits behind «Show all»", shown(hasTestTag("row.logins.l5")))
        compose.onNodeWithTag("showAll.activity").performScrollTo()
        compose.onNodeWithText(text(R.string.ios_tabs_section_show_all, 5)).assertExists()

        compose.onNodeWithTag("showAll.logins").performScrollTo().performClick()
        settleUntil(hasTestTag("sectionPage.logins"))
        assertTrue(shown(hasTestTag("row.logins.l8")))
        assertFalse("only this section", shown(hasTestTag("row.activity.a1")))

        val search = compose.onNodeWithTag("section.search")
        search.performTextInput("BANK")
        compose.waitForIdle()
        assertTrue(shown(hasTestTag("row.logins.l5")))
        assertFalse(shown(hasTestTag("row.logins.l1")))
        search.performTextReplacement("bankzzz")
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.ios_tabs_section_search_none)).assertExists()
        assertEquals("a name while something is typed", text(android.R.string.search_go), search.fetchSemanticsNode().config[SemanticsProperties.HintText])
        compose.onNodeWithContentDescription(text(R.string.android_search_clear)).performClick()
        compose.waitForIdle()
        assertTrue("all of them again", shown(hasTestTag("row.logins.l1")))
    }

    @Test
    fun theSectionsPageAndItsSearchSurviveTheProcessAndBackGoesThroughIt() {
        openVault()
        compose.onNodeWithTag("showAll.logins").performScrollTo().performClick()
        settleUntil(hasTestTag("sectionPage.logins"))
        compose.onNodeWithTag("section.search").performTextInput("travel")
        compose.waitForIdle()

        restoreAsAfterTheProcessDied("passwords", pushed = false, ModulePageLink.Section("logins"))
        settleUntil(hasTestTag("row.logins.l8"))
        assertFalse("the search is still there", shown(hasTestTag("row.logins.l1")))

        tap("row.logins.l8")
        settleUntil(hasTestTag("page.title"))
        Espresso.pressBackUnconditionally()
        settleUntil(hasTestTag("sectionPage.logins"))
        Espresso.pressBackUnconditionally()
        settleUntil(hasTestTag("showAll.logins"))
    }

    @Test
    fun aRowsOwnActionRunsOnATapAndHasNoMenuButton() {
        openVault()
        assertFalse(shown(hasTestTag("rowActions.connections.pair")))
        val row = compose.onNodeWithTag("row.connections.pair").fetchSemanticsNode().config
        assertEquals("Connect a computer", row[SemanticsActions.OnClick].label)
        assertEquals(null, row.getOrNull(SemanticsProperties.ContentDescription))
        tap("row.connections.pair")
        settleUntil(hasText("This action is not in the demo."))
        assertEquals(listOf(TabActionRequest("connections", "pair", "pair")), fake.receivedTabActions())
    }
}
