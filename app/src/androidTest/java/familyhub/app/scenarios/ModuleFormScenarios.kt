package familyhub.app.scenarios

import android.Manifest
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * The forms of the fake hub's school tab («Diary»): a header button opens one without sending anything, the submit waits
 * for the required fields, a date-time is picked, and the submit sends the form once with the action that opened it;
 * the "Portal login" form shows its inputs, offers autofill and asks before losing what was typed; a form sealed to a
 * device is not drawn (`fh:ios/FamilyHubUITests/ModuleFormUITests.swift`, `ModuleFormFieldsUITests.swift`,
 * `FormSheetUITests.swift` and `DeviceFormUITests.swift`, family-hub v1.16.0).
 */
class ModuleFormScenarios : AppScenario() {
    private val submit = hasTestTag("form.submit")
    private val isPassword = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)

    private fun field(key: String) = hasTestTag("field.$key")

    /** The document's action [id] as the module names it. */
    private fun actionTitle(id: String) =
        runBlocking { FakeHub().tab("school", "en") }.actions.first { it.id == id }.title

    private fun autofill(type: ContentType) = SemanticsMatcher.expectValue(SemanticsProperties.ContentType, type)

    /** [stage] changes the module's form before it is opened. */
    private fun openPortalLogin(stage: FakeHub.() -> Unit = {}) {
        launch()
        hub.stage()
        tap(tab("Diary"))
        tap(actionTitle("portal_login"))
        shown("Only the diary service can read the password.", "the form is open")
    }

    private fun assertNothingSent() {
        assertEquals(emptyList<FakeHub.FormPost>(), hub.receivedForms())
        assertEquals(emptyList<TabActionRequest>(), hub.receivedTabActions())
    }

    @Test
    fun aDocumentActionsFormIsFilledAndSentOnce() {
        launch()
        tap(tab("Diary"))
        tap(actionTitle("add_note"))
        shown("New note", "the form's own title")
        assertNothingSent()
        shown(submit, "the required note is empty").assertIsNotEnabled()

        shown(field("text")).performTextInput("Bring the slip")
        // An empty date-time offers a button, which takes the next full hour; the pickers then change its day.
        val nextHour = LocalDateTime.now().truncatedTo(ChronoUnit.HOURS).plusHours(1)
        tap(field("when"))
        tap(field("when"))
        val picked = nextHour.plusMonths(1).withDayOfMonth(15)
        tap(hasContentDescription("Change to next month"))
        tap(hasText(DateTimeFormatter.ofPattern("MMMM d, yyyy", Locale.US).format(picked), substring = true) and hasClickAction())
        tap(text(R.string.common_next))
        tap(text(R.string.common_done))
        shown(submit).assertIsEnabled()
        tap(submit)

        waitFor("the form is sent") { hub.receivedForms().isNotEmpty() }
        waitUntilGone(hasText("New note"), "the form closes")
        shown("Bring the slip", "the module's new document has the note").performScrollTo()
        letRun(1_000)
        val sent = hub.receivedForms().single()
        assertEquals("note", sent.form)
        assertEquals("sent with its opener", TabActionRequest.document("add_note"), sent.request.opener)
        val time = sent.request.values.getValue("when")
        assertNotNull("RFC 3339 with an offset: $time", Regex("""T\d{2}:00:00([+-]\d{2}:\d{2}|Z)$""").find(time))
        assertEquals("the picked day, at the hour offered first", picked, OffsetDateTime.parse(time).toLocalDateTime())
        assertInFront()
    }

    @Test
    fun theLoginFormOffersAutofill() {
        openPortalLogin()

        shown(field("site")).assertTextContains("https://school.example.org")
        shown(field("login") and autofill(ContentType.Username))
        shown(field("password") and autofill(ContentType.Password) and isPassword, "the sealed password is a secure field")
        assertNothingSent()
    }

    @Test
    fun aSealedLoginIsAVisibleFieldAndATapAnywhereInItsRowFocusesIt() {
        openPortalLogin {
            val login = FormField(
                "login", LocalizedText(mapOf("en" to "Login")), SetupFieldType.Sealed, required = true, autocomplete = "username",
            )
            addFormField("school", "portal_login", login)
            addFormField("school", "portal_login", FormField("alias", LocalizedText(mapOf("en" to "Name")), SetupFieldType.Text))
        }
        tap(field("password"))
        shown(field("login")).assertIsNotFocused()

        // The field's label is part of its row.
        shown("Login").performScrollTo()
        tap(hasText("Login"))
        shown(field("login"), "a tap on the row focuses the input").assertIsFocused().performTextInput("alice")

        shown(field("login")).assertTextContains("alice")
        assertFalse("the login is sealed on send, but it is no dotted field", exists(field("login") and isPassword))
        assertTrue("a password is one", exists(field("password") and isPassword))
        assertTrue(exists(field("alias")))
        assertNothingSent()
    }

    @Test
    fun closingAsksBeforeLosingWhatWasTyped() {
        openPortalLogin()
        shown(field("login")).performTextInput("alice@example.com")
        tap(field("password"))
        shown(field("password")).performTextInput("hunter2")
        waitFor("the keyboard is up") { keyboard() != null }

        // The eye keeps the keyboard: the password shows as text, still focused.
        tap(hasContentDescription("${text(R.string.common_show)}, Password"))
        shown(field("password")).assertTextContains("hunter2").assertIsFocused()
        assertNotNull("the keyboard stays up", keyboard())
        shown(submit).assertIsEnabled()

        tap(hasTestTag("form.close"))
        shown(text(R.string.android_form_discard_title))
        tap(text(R.string.android_form_keep_editing))
        waitUntilGone(hasText(text(R.string.android_form_discard_title)))
        shown(field("login"), "what was typed stays").assertTextContains("alice@example.com")

        tap(hasTestTag("form.close"))
        tap(text(R.string.android_form_discard))
        waitUntilGone(submit, "the form closes")
        assertNothingSent()
    }

    /**
     * `DeviceFormUITests` as far as it goes without this device's confirmation keys (docs/PLAN.md, B2): a form with a field
     * sealed to the person's device is not drawn, and nothing is sent.
     */
    @Test
    fun aFormSealedToADeviceIsNotDrawn() {
        launch()
        val password = FormField("password", LocalizedText(mapOf("en" to "Password")), SetupFieldType.Sealed, seal = "device")
        hub.addFormField("school", "portal_login", password)
        tap(tab("Diary"))
        tap(actionTitle("portal_login"))

        shown(text(R.string.android_form_iphone_title), "the form says where to fill it in")
        assertFalse("no field drawn", exists(field("password")) || exists(field("site")))
        assertFalse("nothing to send", exists(submit))
        assertNothingSent()
    }

    /** The note form made one required `scan: qr` field: it opens on the device's camera, and the code can be typed. */
    @Test
    fun aFormThatIsOneScanFieldOpensOnTheCamera() {
        allowTheCamera()
        launch()
        hub.removeFormField("school", "note", "when")
        hub.addFormField("school", "note", scanField())
        tap(tab("Diary"))
        tap(actionTitle("add_note"))

        shown(hasTestTag("scan.viewfinder"), "the camera")
        shown(text(R.string.ios_forms_scan_title))
        assertFalse(exists(submit))
        assertNothingSent()

        tap(hasTestTag("scan.manual"))
        shown(field("text")).performTextInput("K7QXM2PAR9TDW4HE")
        tap(submit)
        waitFor("the code reached the hub") { hub.receivedForms().size == 1 }
        assertEquals("K7QXM2PAR9TDW4HE", hub.receivedForms().single().request.values["text"])
    }

    @Test
    fun aScanFieldsButtonOpensTheCameraOverTheForm() {
        allowTheCamera()
        launch()
        hub.addFormField("school", "note", scanField())
        tap(tab("Diary"))
        tap(actionTitle("add_note"))

        tap(hasTestTag("field.text.scan"))
        shown(text(R.string.ios_tabs_field_scan_hint))
        tap(hasTestTag("scan.close"))
        shown(field("text"), "back on the form")
        assertNothingSent()
    }

    private fun scanField() =
        FormField("text", LocalizedText(mapOf("en" to "Code")), SetupFieldType.Text, required = true, scan = "qr")

    private fun allowTheCamera() =
        instrumentation.uiAutomation.grantRuntimePermission(instrumentation.targetContext.packageName, Manifest.permission.CAMERA)
}
