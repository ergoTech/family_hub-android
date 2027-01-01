package familyhub.app.ui.services

import android.content.Context
import android.view.View
import androidx.annotation.StringRes
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.printToString
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import familyhub.app.DebugLaunch
import familyhub.app.R
import familyhub.app.model.AppModel
import familyhub.app.model.FakeAppEnvironment
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.app.ui.offTheBar
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.fakehub.SetupCodeLinking
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupCode
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupState
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * C3 through the whole app on a `FakeHub`: the Setup row opens the page, the fields scroll above the pinned submit
 * button, and with the keyboard up (`fakeLongForms`) every field can still be reached. The iPhone app's UI test of this
 * is `KeyboardSafeFormUITests` (`fh:ios/FamilyHubUITests/`, family-hub v1.11.0); the keyboard is simulated here by the
 * insets the system sends when it shows one (Robolectric has no keyboard to open).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-xhdpi")
class SetupScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = MainScope()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var rootView: View? = null

    @After
    fun tearDown() = scope.cancel()

    private fun text(@StringRes id: Int, vararg args: Any) = context.getString(id, *args)

    /** Opens the app on [scenario], on the Services tab. The step-up is fresh, so a write needs no prompt. */
    private fun open(
        scenario: Scenario = Scenario.Default,
        longForms: Boolean = false,
        setupCode: SetupCodeLinking? = null,
        client: (FakeHub) -> HubApi = { it },
        lifecycleOwner: LifecycleOwner? = null,
    ): FakeHub {
        val fake = FakeHub(scenario, stepUpFresh = true)
        if (longForms) DebugLaunch.addLongForms(fake)
        setupCode?.let(fake::offerSetupCode)
        val model = AppModel(FakeAppEnvironment(listOf(fake), language = { "en" }, words = { id, args -> context.getString(id, *args.toTypedArray()) }, client = client), scope)
        compose.setContent {
            val view = LocalView.current
            SideEffect { rootView = view }
            CompositionLocalProvider(LocalLifecycleOwner provides (lifecycleOwner ?: LocalLifecycleOwner.current)) {
                FamilyHubTheme(darkTheme = false) { AppRoot(model) }
            }
        }
        compose.runOnUiThread { model.start() }
        compose.waitForIdle()
        compose.onNode(hasText(text(R.string.tab_connect)) and hasClickAction()).performClick()
        compose.waitForIdle()
        return fake
    }

    /** Frames, with the looper let go, until [label] is shown (at most five seconds): the hub answers off the UI thread. */
    private fun settleUntil(label: String) = settleUntil("\"$label\"") { compose.onAllNodes(offTheBar(label)).fetchSemanticsNodes().isNotEmpty() }

    private fun settleUntil(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < end) {
            compose.mainClock.advanceTimeByFrame()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(20)
        }
        throw AssertionError("$what never showed up. On screen:\n" + compose.onRoot().printToString(maxDepth = 14))
    }

    private fun tap(label: String) {
        settleUntil(label)
        val node = compose.onNode(offTheBar(label))
        try {
            node.performScrollTo()
        } catch (_: AssertionError) {
        }
        node.performClick()
        compose.waitForIdle()
    }

    private fun tag(name: String) = compose.onNodeWithTag(name)

    private fun settleUntilTag(name: String) =
        settleUntil("the tag $name") { compose.onAllNodesWithTagOrEmpty(name) }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTagOrEmpty(name: String): Boolean =
        onAllNodes(hasTestTag(name)).fetchSemanticsNodes().isNotEmpty()

    /** The setup page of the school diary, from the Services tab. */
    private fun openSetup(service: String = "Diary", row: String = text(R.string.connect_setup)) {
        tap(service)
        tap(row)
        settleUntilTag("setup.submit")
    }

    /** What the system sends when a keyboard of [heightDp] opens: the IME inset, visible. */
    private fun showKeyboard(heightDp: Int) {
        val view = checkNotNull(rootView)
        val px = (heightDp * view.resources.displayMetrics.density).toInt()
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, px))
            .setVisible(WindowInsetsCompat.Type.ime(), true)
            .build()
        compose.runOnUiThread { ViewCompat.dispatchApplyWindowInsets(view, insets) }
        compose.waitForIdle()
    }

    private fun bounds(tag: String) = tag(tag).fetchSemanticsNode().boundsInRoot

    // The page

    @Test
    fun theSetupRowOpensThePageWithTheServicesFields() {
        open(Scenario.Trouble)

        openSetup()

        settleUntil(text(R.string.setup_title, "Diary"))
        compose.onNodeWithText(text(R.string.setup_text)).assertExists()
        // The module's own error, in the hub's words.
        compose.onNodeWithText(text(R.string.setup_error_invalid_credentials)).assertExists()
        tag("field.login").assertExists()
        tag("field.password").assertExists()
        compose.onNodeWithText("Diary login").assertExists()
        // A password is typed as dots, with a show button.
        compose.onNodeWithContentDescription(text(R.string.common_show), substring = true).performClick()
        compose.onNodeWithContentDescription(text(R.string.common_hide), substring = true).assertExists()
        compose.onNodeWithText(text(R.string.setup_footer)).assertExists()
    }

    @Test
    fun anEmptySubmitMarksTheRequiredFields() {
        open(Scenario.Trouble)
        openSetup()

        tag("setup.submit").performClick()
        compose.waitForIdle()

        assertEquals(2, compose.onAllNodesWithText(text(R.string.form_required)).fetchSemanticsNodes().size)
    }

    @Test
    fun savingClosesThePageWithTheNewsAndTheRowSaysDone() {
        val fake = open(Scenario.Trouble)
        openSetup()

        tag("field.login").performTextInput("carlos")
        tag("field.password").performTextInput("secret-1")
        tag("setup.submit").performClick()

        settleUntil(text(R.string.setup_saved))
        settleUntil(text(R.string.connect_setup_done))
        assertTrue(kotlinx.coroutines.runBlocking { fake.setup("school").configured })
    }

    @Test
    fun aSteppedSetupShowsItsStepAndTheSealedHint() {
        open(Scenario.Personal)
        openSetup(service = "Notebook", row = text(R.string.connect_setup_mine, "Notebook"))

        settleUntil(text(R.string.setup_step, 1, 2))
        compose.onNodeWithText("The notebook emails a sign-in code to this address.").assertExists()
        // The first step's button goes on to the next step.
        compose.onNodeWithText(text(R.string.common_next)).assertExists()
        tag("field.login").performTextInput("alice@example.com")
        tag("setup.submit").performClick()

        settleUntil(text(R.string.setup_step, 2, 2))
        compose.onNodeWithText(text(R.string.setup_sealed_hint)).assertExists()
        compose.onNodeWithText(text(R.string.common_save)).assertExists()
        compose.onNodeWithText(text(R.string.setup_start_over)).assertExists()
    }

    @Test
    fun aFieldsHelpLineIsUnderItsInputAndReadWithIt() {
        val line = "The login of the diary's site"
        class Helped(private val hub: FakeHub) : HubApi by hub {
            override suspend fun setup(moduleId: String): SetupState {
                val state = hub.setup(moduleId)
                return state.copy(fields = state.fields.map { if (it.key == "login") it.copy(help = LocalizedText(mapOf("en" to line))) else it })
            }
        }
        open(Scenario.Trouble, client = { Helped(it) })
        tap("Diary")
        tap(text(R.string.connect_setup))
        settleUntilTag("field.login")

        tag("field.login.help").assertIsDisplayed()
        assertTrue("the line is under its input", bounds("field.login.help").top >= bounds("field.login").bottom)
        assertTrue("the line is above the next input", bounds("field.login.help").bottom <= bounds("field.password").top)
        val spoken = tag("field.login").fetchSemanticsNode().config[SemanticsProperties.HintText]
        assertTrue(spoken, spoken.endsWith("\n$line"))
        tag("field.login.help").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        // A field without a line draws none.
        compose.onAllNodes(hasTestTag("field.password.help")).assertCountEquals(0)
    }

    @Test
    fun aFieldOfANewerContractShowsUpdateTheAppAndNoSubmit() {
        class Newer(private val hub: FakeHub) : HubApi by hub {
            override suspend fun setup(moduleId: String): SetupState {
                val state = hub.setup(moduleId)
                return state.copy(fields = state.fields.map { if (it.key == "password") it.copy(type = SetupFieldType.fromWire("fingerprint")) else it })
            }
        }
        open(Scenario.Trouble, client = { Newer(it) })

        tap("Diary")
        tap(text(R.string.connect_setup))

        settleUntil(text(R.string.ios_tabs_form_update_title))
        tag("form.update").assertExists()
        compose.onAllNodes(hasTestTag("setup.submit")).assertCountEquals(0)
    }

    // Setup codes (family-hub v1.24.0): the linked-device sample

    /** The linked-device sample's page, past its phone step: at the pairing code. */
    private fun openTheCode() {
        openSetup(service = "Linked device", row = text(R.string.connect_setup_mine, "Linked device"))
        // Not the last step: nothing is saved yet, so the footer does not speak of saving.
        compose.onNodeWithText(text(R.string.android_setup_footer_next)).assertExists()
        compose.onAllNodes(hasText(text(R.string.setup_footer))).assertCountEquals(0)
        tag("field.phone").performTextInput("+48 600 000 000")
        tag("setup.submit").performClick()
        settleUntilTag("setup.code.pairing")
    }

    @Test
    fun aWaitingStepShowsTheCodeWithCopyAndChecks() {
        val fake = open(setupCode = SetupCodeLinking.Manual)
        openTheCode()

        settleUntil(text(R.string.setup_step, 2, 2))
        compose.onNodeWithText("Type this code on your other device: Settings → Linked devices.").assertExists()
        // Read character by character, with its label; nothing to type, so not the words about what is typed.
        tag("setup.code.pairing").assert(hasContentDescription("Pairing code, K 7 Q M - 2 X 9 P"))
        compose.onAllNodes(hasText(text(R.string.setup_text))).assertCountEquals(0)
        compose.onNodeWithText(text(R.string.android_setup_waiting)).assertExists()
        compose.onNodeWithText(text(R.string.setup_start_over)).assertExists()

        tag("setup.code.pairing.copy").performClick()
        val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
        assertEquals("K7QM-2X9P", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        // A sensitive clip: the system's preview and the keyboard's history leave it out.
        assertEquals(true, clipboard.primaryClip?.description?.extras?.getBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE))

        // «Check» in place of «Save», a read: nothing is linked yet, so the page stays as it is.
        tag("setup.submit").assert(hasText(text(R.string.android_setup_check)))
        tag("setup.submit").performClick()
        compose.waitForIdle()
        tag("setup.code.pairing").assertExists()
        // The other device takes the code: «Check» finds it done, and the page shows the done card in place, as after its
        // own re-read (no «Settings saved», nothing was saved).
        fake.linkSetupCode()
        tag("setup.submit").performClick()
        settleUntil(text(R.string.setup_done_person))
        compose.onAllNodes(hasText(text(R.string.setup_saved))).assertCountEquals(0)
        compose.onAllNodes(hasTestTag("setup.code.pairing")).assertCountEquals(0)
        assertEquals(listOf("linked:phone"), fake.receivedSetupPuts())
    }

    @Test
    fun aWaitingStepStopsReadingAfterFailuresAndOffersARetry() {
        var failing = false
        val fake = open(setupCode = SetupCodeLinking.Manual, client = { hub ->
            object : HubApi by hub {
                override suspend fun setup(moduleId: String): SetupState {
                    if (failing && moduleId == "linked") throw HubError(HubErrorCode.Upstream, status = 502)
                    return hub.setup(moduleId)
                }
            }
        })
        openTheCode()
        failing = true
        // The page's own reads fail in a row: it stops, says so, and keeps the last code. One wait per step of the clocks.
        var steps = 0
        while (compose.onAllNodes(hasTestTag("setup.refresh_failed")).fetchSemanticsNodes().isEmpty()) {
            if (steps++ > 60) throw AssertionError("never stopped:\n" + compose.onRoot().printToString(maxDepth = 14))
            compose.mainClock.advanceTimeBy(SetupCode.WAIT_SECONDS * 1000L)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(SetupCode.WAIT_SECONDS.toLong()))
            Thread.sleep(20)
        }
        compose.onNodeWithText(text(R.string.android_setup_refresh_failed)).assertExists()
        compose.onAllNodes(hasText(text(R.string.android_setup_waiting))).assertCountEquals(0)
        tag("setup.code.pairing").assertExists()
        // The retry reads again: linked meanwhile, the page shows the done card.
        failing = false
        fake.linkSetupCode()
        tag("setup.refresh_retry").performClick()
        settleUntil(text(R.string.setup_done_person))
        assertEquals(listOf("linked:phone"), fake.receivedSetupPuts())
    }

    @Test
    fun aWaitingStepIsReadAgainByItselfUntilItIsDone() {
        // The Services tab reads the step once after the phone: the page's own read is the second.
        val fake = open(setupCode = SetupCodeLinking.AfterReads(2))
        openTheCode()

        // Every few seconds of the page's own clock, the setup is read again; once linked, the page says so.
        val end = System.currentTimeMillis() + 5_000
        while (compose.onAllNodes(hasText(text(R.string.setup_done_person))).fetchSemanticsNodes().isEmpty()) {
            if (System.currentTimeMillis() > end) throw AssertionError("never done:\n" + compose.onRoot().printToString(maxDepth = 14))
            // The page's clock and the main looper's (where its reads wait between the frames) move on together.
            compose.mainClock.advanceTimeBy(500)
            shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            Thread.sleep(20)
        }
        compose.onAllNodes(hasTestTag("setup.code.pairing")).assertCountEquals(0)
        // Only the phone was written: the reads are reads.
        assertEquals(listOf("linked:phone"), fake.receivedSetupPuts())
    }

    @Test
    fun aWaitingStepIsReadAtOnceWhenThePageShowsAgain() {
        class Page : LifecycleOwner {
            val registry = LifecycleRegistry(this)
            override val lifecycle: Lifecycle get() = registry
        }
        val page = Page()
        compose.runOnUiThread { page.registry.currentState = Lifecycle.State.RESUMED }
        val fake = open(setupCode = SetupCodeLinking.Manual, lifecycleOwner = page)
        openTheCode()
        // The person leaves for the other app, and the code is taken there.
        compose.runOnUiThread { page.registry.currentState = Lifecycle.State.CREATED }
        compose.waitForIdle()
        fake.linkSetupCode()
        compose.runOnUiThread { page.registry.currentState = Lifecycle.State.RESUMED }
        // Only frames pass, far less than the wait between two reads.
        val frames = compose.mainClock.currentTime
        settleUntil(text(R.string.setup_done_person))
        assertTrue(compose.mainClock.currentTime - frames < SetupCode.WAIT_SECONDS * 1000L)
    }

    @Test
    fun aModuleWithNothingToSetUpHasNoSetupRow() {
        class NothingToSetUp(private val hub: FakeHub) : HubApi by hub {
            override suspend fun account() = hub.account().let { a ->
                a.copy(modules = a.modules.map { if (it.id == "school") it.copy(hasSetup = false, configured = false) else it })
            }
        }
        open(Scenario.Default, client = { NothingToSetUp(it) })

        tap("Diary")
        settleUntil(text(R.string.ios_services_connect_title))
        compose.onAllNodes(hasText(text(R.string.connect_setup))).assertCountEquals(0)
        compose.onAllNodes(hasText(text(R.string.connect_setup_needed))).assertCountEquals(0)
    }

    // The keyboard (`fakeLongForms YES`)

    /** Every field of the long form, in the order the page draws them. */
    private val longForm = listOf("login", "password") + (1..6).map { "extra$it" }

    @Test
    fun everyFieldOfALongFormIsReachableWithTheKeyboardOpen() {
        open(Scenario.Default, longForms = true)
        openSetup()
        showKeyboard(heightDp = 300)

        val density = checkNotNull(rootView).resources.displayMetrics.density
        val rootHeight = compose.onRoot().fetchSemanticsNode().size.height
        val keyboardTop = rootHeight - 300 * density
        val submit = bounds("setup.submit")
        // The button stays above the keyboard, whole, and the list ends above the button.
        assertTrue("the submit button is above the keyboard: ${submit.bottom} > $keyboardTop", submit.bottom <= keyboardTop + 1)
        assertTrue("the list ends above the button", bounds("setup.list").bottom <= submit.top + 1)
        for (key in longForm) {
            tag("field.$key").performScrollTo()
            compose.waitForIdle()
            tag("field.$key").assertIsDisplayed()
            val field = bounds("field.$key")
            val list = bounds("setup.list")
            assertTrue("$key is inside the list: $field vs $list", field.top >= list.top - 1 && field.bottom <= list.bottom + 1)
            assertTrue("$key is above the button: ${field.bottom} > ${submit.top}", field.bottom <= bounds("setup.submit").top + 1)
        }
        // The button did not move while the person went down the list.
        assertEquals(submit, bounds("setup.submit"))
    }

    @Test
    fun theLongFormIsReachableWithoutTheKeyboardToo() {
        open(Scenario.Default, longForms = true)
        openSetup()

        for (key in longForm) {
            tag("field.$key").performScrollTo()
            tag("field.$key").assertIsDisplayed()
        }
        tag("setup.submit").assertIsDisplayed()
    }

    @Test
    fun theDebugLaunchAddsSixFieldsToTheSchoolSetup() {
        val fake = FakeHub(Scenario.Default)
        DebugLaunch.addLongForms(fake)
        val fields = kotlinx.coroutines.runBlocking { fake.setup("school").fields.map { it.key } }
        assertEquals(listOf("login", "password") + (1..6).map { "extra$it" }, fields)
    }
}
