package familyhub.app.ui

import android.os.Looper
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityCheckOptions
import com.github.takahirom.roborazzi.RoborazziATFAccessibilityChecker
import com.github.takahirom.roborazzi.checkRoboAccessibility
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckPreset
import com.google.android.apps.common.testing.accessibility.framework.checks.TextContrastCheck
import com.google.android.apps.common.testing.accessibility.framework.uielement.ViewHierarchyElement
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import familyhub.app.model.FamilyApp
import familyhub.app.model.ModuleFormModel
import familyhub.app.model.SavedLoginRig
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.tabs.ModuleFormPage
import java.time.Duration
import kotlinx.coroutines.runBlocking
import org.hamcrest.Description
import org.hamcrest.TypeSafeMatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A module's form with every field type: Google's Accessibility Test Framework finds nothing, warnings included; a
 * screen reader gets each field's words with it; a refusal is felt; the keyboard hides nothing for good.
 */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h2400dp-xhdpi")
class FormAccessibilityTest {
    val compose = createComposeRule()

    // A form leaves a field focused, its cursor blinking. What that has queued runs once the screen is gone: left in the
    // queue, it stops the frames of the tests after this one in the same JVM.
    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(
            object : ExternalResource() {
                override fun after() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            },
        )
        .around(compose)

    private val app = FamilyApp.make(stepUpFresh = true)

    @After
    fun tearDown() = app.close()

    @Test
    fun everyTypeLight() = check(app.everyTypeForm(), darkTheme = false)

    @Test
    fun everyTypeDark() = check(app.everyTypeForm(), darkTheme = true)

    @Test
    @Config(qualifiers = "+h4000dp", fontScale = 2f)
    fun everyTypeLargeType() = check(app.everyTypeForm(), darkTheme = false)

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun everyTypeArabic() = check(app.everyTypeForm("ar"), darkTheme = false)

    /** The refusal clears the sealed password, so a prompt is measured too. */
    @Test
    fun refused() = check(refusedForm(), darkTheme = false)

    @Test
    fun refusedDark() = check(refusedForm(), darkTheme = true)

    private fun refusedForm(): ModuleFormModel = app.everyTypeForm().also {
        it.type("site", REFUSED_ADDRESS)
        runBlocking { it.submit() }
    }

    @Test
    fun emojiHeader() {
        val (own, model) = emojiForm()
        try {
            check(model, darkTheme = false, shown = "field.icon")
        } finally {
            own.close()
        }
    }

    @Test
    fun sealedFieldsFilled() = sealed(darkTheme = false)

    @Test
    fun sealedFieldsFilledDark() = sealed(darkTheme = true)

    @Test
    @Config(fontScale = 2f)
    fun sealedFieldsLocked() = sealed(darkTheme = false) { it.leaveScreen() }

    private fun sealed(darkTheme: Boolean, arrange: (ModuleFormModel) -> Unit = {}) {
        val rig = SavedLoginRig()
        try {
            val form = runBlocking { rig.opened() }
            // In a box with a short text the check measures the card at its corners in place of the words.
            form.type("alias", "The family's account, as the assistants call it")
            check(form.also(arrange), darkTheme, shown = "form.sealed.footer")
        } finally {
            rig.app.close()
        }
    }

    @Test
    fun anInputSaysItsLabelBadgeAndHelpAndStillWhatIsTyped() {
        show(app.everyTypeForm())
        val note = compose.onNodeWithTag("field.note").fetchSemanticsNode().config
        assertEquals("A rather long name of the note\noptional\nShown in the list of notes.", note[SemanticsProperties.HintText])
        assertEquals("Buy milk for the school trip", note[SemanticsProperties.EditableText].text)
        // A content description would be read instead of the typed text.
        assertEquals(null, note.getOrNull(SemanticsProperties.ContentDescription))
    }

    @Test
    fun aRefusedInputSaysTheModulesSentence() {
        val model = refusedForm()
        show(model)
        val site = compose.onNodeWithTag("field.site").fetchSemanticsNode().config
        assertEquals(model.problem?.text, site[SemanticsProperties.Error])
    }

    @Test
    fun aChoiceAndADateSayTheirNames() {
        show(app.everyTypeForm())
        assertEquals("Room\nRoom r2", said("field.room"))
        assertEquals("Choose date and time\nUntil\noptional", said("field.until"))
        assertTrue(said("field.when"), said("field.when").endsWith("\nWhen\noptional\nIn your time zone."))
        // The words inside the buttons are not said a second time.
        for (text in listOf("Choose date and time", said("field.when").substringBefore('\n'))) {
            compose.onNodeWithText(text, useUnmergedTree = true)
                .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility))
        }
        // The segments are elements of their own: the label above them says the help.
        val kind = compose.onNodeWithText("Kind").fetchSemanticsNode().config[SemanticsProperties.ContentDescription]
        assertEquals(listOf("Kind\nAn event is also put in the calendar."), kind)
    }

    @Test
    fun aRefusedEmojiSaysTheSentenceWithItsTile() {
        val (own, model) = emojiForm(refusal = "This picture is taken.")
        try {
            runBlocking { model.submit() }
            show(model)
            val icon = compose.onNodeWithTag("field.icon").fetchSemanticsNode().config
            assertEquals("This picture is taken.", icon[SemanticsProperties.Error])
            assertEquals("Icon\nShown beside the note.", icon[SemanticsProperties.HintText])
        } finally {
            own.close()
        }
    }

    @Test
    fun eachRefusalIsFeltOnce() {
        val (own, model) = emojiForm(refusal = "This picture is taken.")
        val felt = mutableListOf<HapticFeedbackType>()
        val haptic = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        }
        try {
            compose.setContent {
                CompositionLocalProvider(LocalHapticFeedback provides haptic) {
                    FamilyHubTheme(darkTheme = false) { ModuleFormPage(model, close = {}, submit = {}) }
                }
            }
            compose.waitForIdle()
            assertEquals(emptyList<HapticFeedbackType>(), felt)
            repeat(2) { time ->
                compose.runOnIdle { runBlocking { model.submit() } }
                compose.waitForIdle()
                assertEquals(List(time + 1) { HapticFeedbackType.Reject }, felt)
            }
        } finally {
            own.close()
        }
    }

    /** The keyboard as window insets: what it covers is left out of the form, and the rest scrolls. */
    @Test
    @Config(qualifiers = "+h640dp", fontScale = 2f)
    fun theKeyboardLeavesTheSubmitButtonAndTheFocusedFieldInReach() {
        var view: android.view.View? = null
        val model = app.everyTypeForm()
        compose.setContent {
            view = LocalView.current
            FamilyHubTheme(darkTheme = false) { ModuleFormPage(model, close = {}, submit = {}) }
        }
        compose.waitForIdle()
        compose.onNodeWithTag("field.pin").performScrollTo().performClick()
        val root = compose.runOnIdle { view!! }
        compose.runOnUiThread {
            val keyboard = WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, KEYBOARD_PX))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build()
            ViewCompat.dispatchApplyWindowInsets(root, keyboard)
        }
        compose.waitForIdle()
        val top = compose.runOnIdle { root.height - KEYBOARD_PX }
        val list = compose.onNodeWithTag("form.list").fetchSemanticsNode().boundsInRoot
        assertTrue("the list ends at ${list.bottom}, the keyboard starts at $top", list.bottom <= top)
        compose.onNodeWithTag("form.submit").assertIsDisplayed()
        val pin = compose.onNodeWithTag("field.pin").assertIsFocused().fetchSemanticsNode()
        // All of it, not a sliver left at the list's edge.
        assertEquals(pin.size.height.toFloat(), pin.boundsInRoot.height, 1f)
        assertTrue("the field ${pin.boundsInRoot} is not above $top", pin.boundsInRoot.bottom <= top)
        compose.onNodeWithTag("field.until").performScrollTo().assertIsDisplayed()
    }

    private fun said(tag: String): String =
        compose.onNodeWithTag(tag).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()

    private fun show(model: ModuleFormModel) {
        compose.setContent { FamilyHubTheme(darkTheme = false) { ModuleFormPage(model, close = {}, submit = {}) } }
        compose.waitForIdle()
    }

    /** [shown] is a field of the loaded form: a form still on its placeholders would pass the check unread. */
    private fun check(model: ModuleFormModel, darkTheme: Boolean, shown: String = "field.kind") {
        compose.setContent {
            FamilyHubTheme(darkTheme = darkTheme) {
                Surface(Modifier.fillMaxSize()) { ModuleFormPage(model, close = {}, submit = {}) }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithTag(shown, useUnmergedTree = true).assertExists()
        compose.onRoot().checkRoboAccessibility(
            roborazziATFAccessibilityCheckOptions = RoborazziATFAccessibilityCheckOptions(
                checker = RoborazziATFAccessibilityChecker(
                    preset = AccessibilityCheckPreset.LATEST,
                    suppressions = NoWordsToMeasure,
                ),
                failureLevel = RoborazziATFAccessibilityChecker.CheckLevel.Warning,
            ),
        )
    }
}

/** About the height of a phone's keyboard at the test's density. */
private const val KEYBOARD_PX = 600

/** The address the portal refuses: its field is drawn in the colour of a problem. */
private const val REFUSED_ADDRESS = "http://school.example.org"

/**
 * The contrast check reads the pixels of a box as its words. Left out are the boxes where those are not words the app
 * has to make readable: a button that is off (WCAG 1.4.3 asks nothing of it); an empty input, which has only its
 * cursor, and a hidden secret, only its dots; and the refused input, whose red cursor and underline are measured in
 * place of its text. The check does not look at the words hidden from a screen reader either (a label, a badge, a
 * help line: the input says them), so a green run says nothing about their contrast.
 */
private object NoWordsToMeasure : TypeSafeMatcher<AccessibilityViewCheckResult>() {
    override fun matchesSafely(result: AccessibilityViewCheckResult): Boolean {
        val element = result.element ?: return false
        if (result.sourceCheckClass != TextContrastCheck::class.java) return false
        // The words of a button are an element of their own, inside the one that is off.
        var box: ViewHierarchyElement? = element
        while (box != null) {
            if (!box.isEnabled) return true
            box = box.parentView
        }
        if (element.isEditable != true) return false
        val typed = element.text?.toString().orEmpty()
        return typed.all { it == DOT } || typed == REFUSED_ADDRESS
    }

    override fun describeTo(description: Description) {
        description.appendText("the contrast of a box with no words to read")
    }

    /** What the password transformation draws. */
    private const val DOT = '\u2022'
}
