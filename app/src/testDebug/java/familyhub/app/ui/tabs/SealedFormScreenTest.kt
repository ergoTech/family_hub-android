package familyhub.app.ui.tabs

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import familyhub.app.R
import familyhub.app.model.AppTab
import familyhub.app.model.DeviceGate
import familyhub.app.model.ModuleFormModel
import familyhub.app.model.ModuleFormModel.SealedMode
import familyhub.app.model.ModuleTabModel
import familyhub.app.model.SavedLoginRig
import familyhub.app.model.formField
import familyhub.app.model.formRefused
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppRoot
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.models.SetupFieldType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A lifecycle standing at one state, moved by hand. Main thread only. */
internal class LifecycleOwnerAt(state: Lifecycle.State) : LifecycleOwner {
    private val registry = LifecycleRegistry.createUnsafe(this).also { it.currentState = state }
    override val lifecycle: Lifecycle get() = registry

    fun move(state: Lifecycle.State) {
        registry.currentState = state
    }
}

/**
 * A form with fields sealed to the device on the screen: the opened values are masked, covered while the app is not in front
 * and gone once it has left the screen; what a form that is not drawn says, and the way to this phone's keys
 * (`fh:ios/FamilyHubUITests/DeviceFormUITests.swift`, family-hub v1.23.0).
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h1000dp-xhdpi")
class SealedFormScreenTest {
    val compose = createAndroidComposeRule<ComponentActivity>()

    /** What a focused field's cursor has queued runs before the next test ([familyhub.app.ui.FormAccessibilityTest]). */
    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(
            object : ExternalResource() {
                override fun after() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            },
        )
        .around(compose)

    /** An activity being made again for a rotation. */
    class RotatingActivity : ComponentActivity() {
        override fun isChangingConfigurations() = true
    }

    private val rig = SavedLoginRig()

    @After
    fun close() = rig.app.close()

    private fun show(form: ModuleFormModel) {
        compose.setContent {
            FamilyHubTheme(darkTheme = false) { Surface(Modifier.fillMaxSize()) { ModuleFormPage(form, close = {}, submit = {}) } }
        }
        compose.waitForIdle()
    }

    private fun text(id: Int) = compose.activity.getString(id)

    /** What the input of [key] shows. */
    private fun shown(key: String) =
        compose.onNodeWithTag("field.$key").fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun gone(tag: String) = compose.onNodeWithTag(tag).assertDoesNotExist()

    private val secret = SavedLoginRig.SECRETS.getValue("password")

    @Test
    fun theOpenedValuesAreMaskedAndTakeNoFocusByThemselves() {
        val form = rig.form()
        show(form)
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        assertEquals("•".repeat(secret.length), shown("password"))
        assertEquals("seen in clear when it was typed", SavedLoginRig.SECRETS["login"], shown("login"))
        compose.onNodeWithTag("form.sealed.footer").assert(
            SemanticsMatcher("says what filled it") { node ->
                val said = node.config.getOrNull(SemanticsProperties.ContentDescription)?.single().orEmpty()
                text(R.string.ios_forms_prefill_filled) in said && text(R.string.ios_forms_prefill_footer) in said
            },
        )
        compose.onNodeWithTag("form.submit").assertIsNotEnabled()
        // The module points at the password: that alone does not open the keyboard on it.
        rig.api.failSubmit += formRefused("Too weak.", field = "password")
        compose.runOnIdle {
            form.type("alias", "work")
            runBlocking { form.submit() }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Too weak.").assertExists()
        compose.onNodeWithTag("field.password").assertIsNotFocused()
    }

    @Test
    fun aShownValueIsInDotsAgainOnceTheAppWasNotInFront() {
        val form = rig.form()
        show(form)
        val show = "${text(R.string.common_show)}, password"
        compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.ContentDescription, listOf(show))).performClick()
        assertEquals(secret, shown("password"))

        compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
        compose.runOnIdle { assertTrue(form.covered) }
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        assertFalse(form.covered)
        assertEquals("•".repeat(secret.length), shown("password"))
    }

    @Test
    fun whileCoveredNothingOfTheFieldsIsReadOrShown() {
        val form = runBlocking { rig.opened() }
        val owner = LifecycleOwnerAt(Lifecycle.State.RESUMED)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                FamilyHubTheme(darkTheme = false) { ModuleFormPage(form, close = {}, submit = {}) }
            }
        }
        compose.runOnIdle { owner.move(Lifecycle.State.STARTED) }
        compose.waitForIdle()
        gone("field.password")
        gone("field.login")
        compose.onNodeWithTag("field.site").assertExists()
        assertEquals(2, compose.onAllNodes(hasTestTag("form.sealed.cover")).fetchSemanticsNodes().size)
        compose.runOnIdle { owner.move(Lifecycle.State.RESUMED) }
        compose.onNodeWithTag("field.password").assertExists()
    }

    @Test
    fun leavingTheScreenWipesAndTheButtonOpensThemAgain() {
        val form = rig.form()
        show(form)
        compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        assertEquals("gone at once, not at the return", SealedMode.Locked, form.sealedMode)
        compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForIdle()
        gone("field.password")
        gone("field.login")
        compose.onNodeWithTag("form.prefill.open").performScrollTo().assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(2, rig.asked)
        assertEquals("•".repeat(secret.length), shown("password"))
    }

    /**
     * A tapped notification opens another tab over an open form, with no stop of the activity: the form's model stays, and
     * nothing on the screen watches it any more.
     */
    @Test
    fun anotherTabInTheFormsPlaceWipesThem() {
        val model = rig.app.model
        compose.setContent { FamilyHubTheme(darkTheme = false) { AppRoot(model) } }
        compose.runOnIdle { model.tab = AppTab.Module("school") }
        compose.waitForIdle()
        val tab = rig.app.hub.keptOrNull(moduleTabKey("school", pushed = false)) as ModuleTabModel
        val row = tab.screen!!.sections.flatMap { it.rows }.first { it.section == "logins" && it.id == "k1" }
        compose.runOnIdle { runBlocking { tab.choose(row.actions.first { it.id == "edit" }, row) } }
        compose.waitForIdle()
        val form = tab.openForm!!
        assertEquals(SealedMode.Prefilled, form.sealedMode)

        compose.runOnIdle { model.tab = AppTab.Family }
        compose.waitForIdle()
        assertEquals("the form is still open there", form, tab.openForm)
        assertEquals(SealedMode.Locked, form.sealedMode)
        assertEquals("", form.values["password"])

        compose.runOnIdle { model.tab = AppTab.Module("school") }
        compose.waitForIdle()
        gone("field.password")
        assertEquals("nothing is opened by itself", 1, rig.asked)
        compose.onNodeWithTag("form.prefill.open").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(SealedMode.Prefilled, form.sealedMode)
    }

    @Test
    fun aRotationKeepsThem() {
        val form = runBlocking { rig.opened() }
        val owner = LifecycleOwnerAt(Lifecycle.State.RESUMED)
        val rotating = compose.runOnUiThread { RotatingActivity() }
        var drawn by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, LocalActivity provides rotating) {
                FamilyHubTheme(darkTheme = false) { if (drawn) ModuleFormPage(form, close = {}, submit = {}) }
            }
        }
        compose.runOnIdle { owner.move(Lifecycle.State.CREATED) }
        compose.runOnIdle { drawn = false }
        compose.waitForIdle()
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        assertEquals(secret, form.values["password"])
    }

    @Test
    fun aCancelledPromptSaysSoAndTheEmptyFieldsSayNoChanges() {
        rig.app.software.failure = DeviceKeyError.CANCELLED
        val form = rig.form()
        show(form)
        compose.onNodeWithTag("form.prefill.reason").assert(hasText(text(R.string.ios_forms_prefill_cancel)))
        assertEquals(2, compose.onAllNodes(hasText(text(R.string.ios_forms_prefill_unchanged)))
            .fetchSemanticsNodes().size)
        compose.onNodeWithTag("form.prefill.open").assertExists()
    }

    @Test
    fun withoutKeysTheFormLeadsToThemAndIsReadAgainAfter() {
        rig.app.software.lost += rig.app.record()!!.alias
        val form = rig.form()
        show(form)
        assertEquals(DeviceGate.NeedsKeys, form.gate)
        gone("field.password")
        gone("form.submit")
        compose.onNodeWithTag("form.device.settings").performClick()
        compose.waitForIdle()
        compose.onNodeWithText(text(R.string.push_title)).assertExists()

        rig.app.turnOn()
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertFalse("back at the form, not out of it", form.showsKeys)
        assertEquals(DeviceGate.Ready, form.gate)
        compose.onNodeWithTag("field.password").assertExists()
    }

    @Test
    fun aWeakenedFormIsNotDrawn() {
        runBlocking { rig.loaded() }
        rig.fake.addFormField("school", "edit", formField("password", SetupFieldType.Secret))
        show(rig.form())
        compose.onNodeWithText(text(R.string.ios_tabs_form_weakened_text)).assertExists()
        gone("field.password")
        gone("form.submit")
    }
}
