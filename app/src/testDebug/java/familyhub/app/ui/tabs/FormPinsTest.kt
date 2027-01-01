package familyhub.app.ui.tabs

import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.NativeKeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyPress
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.text.AnnotatedString
import familyhub.app.model.FamilyApp
import familyhub.app.model.ModuleFormModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowKeyEvent

/** A plain field with the module's prefill that becomes a `pins: receiver` one when the form is read again. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h720dp-xhdpi", shadows = [FormPinsTest.DeviceKeyEvent::class])
class FormPinsTest {
    /** Ctrl with a letter types no character on a device; Robolectric's key map gives the letter. */
    @Implements(NativeKeyEvent::class)
    class DeviceKeyEvent : ShadowKeyEvent() {
        @RealObject
        private lateinit var event: NativeKeyEvent

        @Implementation
        fun getUnicodeChar(): Int = if (event.isCtrlPressed) 0 else event.getUnicodeChar(event.metaState)
    }

    @get:Rule
    val compose = createComposeRule()

    private var pins = false

    /** The hub: it calls each submit wrong, and the form it answers from then on has the `pins` field. */
    private val app = FamilyApp.make(
        stepUpFresh = true,
        client = { fake ->
            object : HubApi by fake {
                override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest) = ModuleForm(
                    formId, words("Pair"),
                    fields = listOf(
                        FormField("name", words("Name"), SetupFieldType.Text, value = "Mac"),
                        FormField("code", words("Code"), SetupFieldType.Text, value = "HUBTEXT", pins = if (pins) "receiver" else null),
                    ),
                )

                override suspend fun submitForm(
                    moduleId: String,
                    formId: String,
                    language: String,
                    request: FormRequest,
                ): TabActionResult {
                    pins = true
                    throw HubError(HubErrorCode.Invalid, 400, "invalid")
                }
            }
        },
    )

    private fun words(en: String) = LocalizedText(mapOf("en" to en))

    @After
    fun tearDown() = app.close()

    private fun show(): ModuleFormModel {
        val form = ModuleFormModel("school", "pair", TabActionRequest.document("pair"), "Pair", app.hub, "en")
            .also { runBlocking { it.load() } }
        compose.setContent {
            val scope = rememberCoroutineScope()
            FamilyHubTheme(darkTheme = false) {
                ModuleFormDialog(form, close = {}, submit = { scope.launch { form.submit() } })
            }
        }
        return form
    }

    @Test
    fun undoDoesNotBringTheModulesTextBackIntoAFieldThatBecamePins() {
        val form = show()
        val code = compose.onNodeWithTag("field.code")
        code.performClick()
        code.performTextInput("-")
        undo("code")
        assertEquals("undo works in a plain field", "HUBTEXT", form.values["code"])
        code.performTextInput("-")

        compose.onNodeWithTag("form.submit").performClick()
        compose.waitForIdle()
        assertTrue(form.form!!.pinsField != null)
        assertEquals("", form.values["code"])
        assertEquals("the other fields keep their text", "Mac", form.values["name"])

        code.performClick()
        undo("code")
        assertEquals("", form.values["code"])
    }

    @Test
    fun anInputStillOnTheScreenFromThePlainFieldTypesNothingIntoThePinsOne() {
        val form = show()
        val type = compose.onNodeWithTag("field.code").fetchSemanticsNode().config[SemanticsActions.InsertTextAtCursor].action!!
        // Both before the next frame: the input of the plain field is still there, with the module's text.
        compose.runOnUiThread {
            runBlocking { form.submit() }
            type(AnnotatedString("-"))
        }
        compose.waitForIdle()
        assertTrue(form.form!!.pinsField != null)
        assertEquals("", form.values["code"])

        compose.onNodeWithTag("field.code").performTextInput("K7QX")
        assertEquals("the new input takes what is typed", "K7QX", form.values["code"])
    }

    private fun undo(key: String) {
        for (action in listOf(NativeKeyEvent.ACTION_DOWN, NativeKeyEvent.ACTION_UP)) {
            val event = NativeKeyEvent(0, 0, action, NativeKeyEvent.KEYCODE_Z, 0, NativeKeyEvent.META_CTRL_ON or NativeKeyEvent.META_CTRL_LEFT_ON)
            compose.onNodeWithTag("field.$key").performKeyPress(KeyEvent(event))
        }
        compose.waitForIdle()
    }
}
