package familyhub.app.model

import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.text.input.KeyboardType
import familyhub.app.ui.services.AutofillHint
import familyhub.app.ui.services.FieldSpec
import familyhub.app.ui.services.nextHour
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.sealed.SealException
import familyhub.hubkit.tabs.Autocomplete
import familyhub.hubkit.tabs.FormDatetime
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabAction
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabDocument
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/**
 * A module's forms and document actions on FakeHub's school diary: its «Add a note» (a text and a date-time) and «Portal
 * login» (an address, a login and a sealed password with autofill hints) document actions, and a note's «Edit». The
 * cases of `ModuleFormTests.swift` (`fh:ios/FamilyHubTests/ModuleTabs/`, family-hub v1.16.0) without the device-sealed
 * forms.
 */
class ModuleFormTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** The hub's client of a test: counts what reaches the form routes, answers or fails them as told. */
    private class FormApi(private val fake: FakeHub) : HubApi by fake {
        var formReads = 0
        var submits = 0
        var tabReads = 0
        val formLanguages = mutableListOf<String>()
        var failForm: Throwable? = null
        val failSubmit = ArrayDeque<Throwable>()

        /** When set, a submit goes out only once this is completed. */
        var gate: CompletableDeferred<Unit>? = null

        /** Changes the form the hub answers, from the read with this number on. */
        var rewrite: ((Int, ModuleForm) -> ModuleForm)? = null

        override suspend fun tab(moduleId: String, language: String): TabDocument {
            tabReads++
            return fake.tab(moduleId, language)
        }

        override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm {
            formReads++
            formLanguages += language
            failForm?.let { throw it }
            val form = fake.form(moduleId, formId, language, opener)
            return rewrite?.invoke(formReads, form) ?: form
        }

        override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult {
            submits++
            gate?.await()
            failSubmit.removeFirstOrNull()?.let { throw it }
            return fake.submitForm(moduleId, formId, language, request)
        }
    }

    private class Rig(val model: ModuleTabModel, val api: FormApi, val fake: FakeHub)

    /** 11 December 2026, 20:00 in Warsaw: the fake module refuses a reminder before it. */
    private val now: Instant = FormDatetime.parse("2026-12-11T20:00:00+01:00")!!

    private suspend fun ready(): Rig {
        lateinit var api: FormApi
        val made = FamilyApp.make(stepUpFresh = true, now = { now }, client = { fake -> FormApi(fake).also { api = it } })
            .also { app = it }
        val model = ModuleTabModel("school", "Diary", made.hub, "en")
        model.load()
        return Rig(model, api, made.fake)
    }

    /** Opens a document action's form and reads it. */
    private suspend fun open(model: ModuleTabModel, action: String): ModuleFormModel {
        model.chooseDocument(model.screen!!.actions.first { it.id == action })
        val form = model.openForm!!
        form.load()
        assertTrue(form.form != null)
        return form
    }

    private suspend fun submit(model: ModuleTabModel, form: ModuleFormModel) = model.finish(form, form.submit())

    private fun field(
        key: String,
        type: SetupFieldType,
        value: String? = null,
        autocomplete: String? = null,
        required: Boolean = false,
        seal: String? = null,
        pins: String? = null,
        options: List<FormOption> = emptyList(),
    ) = FormField(
        key, LocalizedText(mapOf("en" to key)), type, required = required, autocomplete = autocomplete, value = value, seal = seal,
        pins = pins, options = options,
    )

    private fun refused(message: String, field: String? = null, code: String? = null) = HubError(
        HubErrorCode.FormRefused, 422, message,
        details = JsonObject(listOfNotNull(field?.let { "field" to JsonPrimitive(it) }, code?.let { "code" to JsonPrimitive(it) }).toMap()),
    )

    // Document actions

    @Test
    fun theDocumentsActionsAreTheHeadersButtons() = runBlocking {
        val model = ready().model
        val screen = model.screen!!
        assertEquals(listOf("add_note", "portal_login"), screen.actions.map { it.id })
        assertEquals(listOf("Add a note", "Portal login"), screen.actions.map { it.title })
        assertEquals(listOf("note", "portal_login"), screen.actions.map { it.form })
        assertTrue(screen.actions.all { it.confirm == null })

        val many = (1..4).map { TabAction("a$it", "A$it") }
        val capped = TabScreen.of(TabDocument(sections = emptyList(), actions = many), "L")
        assertEquals("the contract's two, never more", listOf("a1", "a2"), capped.actions.map { it.id })
        assertNull("a form is the question itself", TabScreen.Action(TabAction("x", "X", confirm = "Sure?", form = "f")).confirm)
    }

    @Test
    fun aFormActionOpensItsFormWithoutSendingAnything() = runBlocking {
        val rig = ready()
        rig.model.chooseDocument(rig.model.screen!!.actions.first { it.id == "add_note" })
        val form = rig.model.openForm!!
        assertEquals("note", form.formId)
        assertEquals(TabActionRequest.document("add_note"), form.opener)
        assertEquals("the action's title until the form's arrives", "Add a note", form.title)
        assertTrue(rig.fake.receivedTabActions().isEmpty())
        form.load()
        assertEquals("New note", form.title)
        assertEquals("Add", form.submitTitle)
        assertEquals("A note for the family, with a reminder if you like.", form.description)
        assertEquals(listOf("en"), rig.api.formLanguages)
    }

    @Test
    fun aPlainDocumentActionIsPostedWithoutSectionAndRow() = runBlocking {
        val rig = ready()
        rig.fake.setDocActions("school", listOf(TabAction("read_all", "Mark all read")))
        rig.model.load(force = true)
        rig.model.chooseDocument(rig.model.screen!!.actions.first())
        assertEquals(listOf(TabActionRequest.document("read_all")), rig.fake.receivedTabActions())
        assertEquals("All read", rig.model.flash)
        assertNull(rig.model.openForm)
    }

    @Test
    fun aDocumentActionWithAQuestionWaitsForTheYes() = runBlocking {
        val rig = ready()
        rig.fake.setDocActions("school", listOf(TabAction("read_all", "Mark all read", confirm = "Mark everything read?")))
        rig.model.load(force = true)
        val action = rig.model.screen!!.actions.first()
        rig.model.chooseDocument(action)
        assertEquals("read_all", rig.model.confirmingDocument?.id)
        assertTrue(rig.fake.receivedTabActions().isEmpty())
        rig.model.confirmingDocument = null
        rig.model.confirmDocument(action)
        assertEquals(listOf(TabActionRequest.document("read_all")), rig.fake.receivedTabActions())
    }

    // The fields

    @Test
    fun eachFieldTypeIsDrawnAndFilled() = runBlocking {
        val model = ready().model
        val note = open(model, "add_note")
        assertEquals(listOf(SetupFieldType.Text, SetupFieldType.Datetime), note.fields.map { it.type })
        assertEquals(listOf(true, false), note.fields.map { it.required })
        assertEquals(mapOf("text" to "", "when" to ""), note.values)
        assertTrue(note.isDrawable)
        assertFalse("the required text is empty", note.canSubmit)
        note.type("text", "   ")
        assertFalse("spaces are no value", note.canSubmit)
        note.type("text", "Bring the slip")
        assertTrue("the date-time may stay empty", note.canSubmit)

        model.closeForm()
        val login = open(model, "portal_login")
        assertEquals(listOf(SetupFieldType.Text, SetupFieldType.Text, SetupFieldType.Sealed), login.fields.map { it.type })
        assertEquals("the module's prefill", "https://school.example.org", login.values["site"])
        assertNull("a sealed field is never prefilled", login.values["password"])
        assertEquals("Only the diary service can read the password.", login.notice)
        assertNull("no submit label: the app's own Save", login.submitTitle)
    }

    @Test
    fun aNoteIsAddedThenEditedWithItsPrefill() = runBlocking {
        val rig = ready()
        val model = rig.model
        val add = open(model, "add_note")
        add.type("text", "Bring the slip")
        add.type("when", "2026-12-12T09:00:00+01:00")
        submit(model, add)
        assertNull("the module took it: the form closes", model.openForm)
        assertEquals("Note added", model.flash)
        val row = model.screen!!.row("notes", "n1")!!
        assertEquals("Bring the slip", row.title)
        assertEquals("2026-12-12T09:00:00+01:00", row.subtitle)
        val posted = rig.fake.receivedForms().last().request
        assertEquals(mapOf("text" to "Bring the slip", "when" to "2026-12-12T09:00:00+01:00"), posted.values)
        assertEquals(TabActionRequest.document("add_note"), posted.opener)

        val edit = row.actions.first { it.id == "edit" }
        assertEquals("note", edit.form)
        assertNull(edit.confirm)
        model.choose(edit, row)
        val form = model.openForm!!
        assertEquals(TabActionRequest("notes", "n1", "edit"), form.opener)
        form.load()
        assertEquals(mapOf("text" to "Bring the slip", "when" to "2026-12-12T09:00:00+01:00"), form.values)
        assertFalse("an edit waits until something changed", form.canSubmit)
        assertFalse(form.isDirty)
        form.type("when", "")
        assertTrue(form.isDirty)
        submit(model, form)
        assertNull("an emptied date-time is sent as \"\"", model.screen!!.row("notes", "n1")!!.subtitle)
        assertEquals(mapOf("text" to "Bring the slip", "when" to ""), rig.fake.receivedForms().last().request.values)
    }

    @Test
    fun aDatetimePrefillWithoutItsOffsetIsNoValue() = runBlocking {
        val rig = ready()
        rig.fake.addFormField("school", "note", field("due", SetupFieldType.Datetime, value = "2026-12-12T09:00"))
        rig.fake.addFormField("school", "note", field("at", SetupFieldType.Datetime, value = "2026-12-12T09:00Z"))
        val form = open(rig.model, "add_note")
        assertEquals("the person's zone could not be known: no value rather than a wrong one", "", form.values["due"])
        assertEquals("2026-12-12T09:00Z", form.values["at"])
    }

    @Test
    fun theFirstPickIsTheNextFullHourOfThePersonsClock() {
        val at = FormDatetime.parse("2026-12-11T20:10:00+01:00")!! // 00:55 in Kathmandu
        val kathmandu = ZoneId.of("Asia/Kathmandu")
        assertEquals("2026-12-12T01:00:00+05:45", FormDatetime.format(nextHour(at, kathmandu), kathmandu))
        val warsaw = ZoneId.of("Europe/Warsaw")
        assertEquals("2026-12-11T21:00:00+01:00", FormDatetime.format(nextHour(at, warsaw), warsaw))
    }

    // Autofill

    @Test
    fun everyAutofillHintHasItsContentType() {
        // Android has no autofill type for an organization's name or a web address.
        val expected = mapOf(
            "address-level2" to ContentType.AddressLocality, "bday" to ContentType.BirthDateFull,
            "country-name" to ContentType.AddressCountry, "current-password" to ContentType.Password,
            "email" to ContentType.EmailAddress, "family-name" to ContentType.PersonLastName,
            "given-name" to ContentType.PersonFirstName, "name" to ContentType.PersonFullName,
            "new-password" to ContentType.NewPassword, "one-time-code" to ContentType.SmsOtpCode,
            "organization" to null, "postal-code" to ContentType.PostalCode,
            "street-address" to ContentType.AddressStreet, "tel" to ContentType.PhoneNumber, "url" to null,
            "username" to ContentType.Username,
        )
        assertEquals("every token of the contract", Autocomplete.tokens, expected.keys)
        for ((token, type) in expected) assertEquals(token, type, AutofillHint.contentType(token))
        assertNull("a token this app does not know", AutofillHint.contentType("cc-number"))
        assertNull(AutofillHint.contentType(null))
        assertEquals(KeyboardType.Uri, AutofillHint.keyboard("url", secure = false))
        assertEquals(KeyboardType.Email, AutofillHint.keyboard("email", secure = false))
        // A phone number gets the phone keyboard, in a setup field as in a form (the same row draws both).
        assertEquals(KeyboardType.Phone, AutofillHint.keyboard("tel", secure = false))
        assertEquals(KeyboardType.Text, AutofillHint.keyboard(null, secure = false))
    }

    @Test
    fun theLoginFormGivesAPasswordManagerALoginAndItsPassword() = runBlocking {
        val form = open(ready().model, "portal_login")
        val types = form.fields.map { AutofillHint.contentType(it.autocomplete) }
        assertEquals("a username next to a current password: one tap fills both", listOf(null, ContentType.Username, ContentType.Password), types)
    }

    // Sealing and refusals

    @Test
    fun aSealedValueGoesOnlySealedForThisFormAndLeavesTheField() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "portal_login")
        form.type("login", "bella")
        form.type("password", "correct horse")
        submit(rig.model, form)
        val sent = rig.fake.receivedForms().last().request.values
        val password = sent.getValue("password")
        assertTrue(password.startsWith("sealed.v1.test-only-key-1."))
        assertFalse(password.contains("correct"))
        assertEquals("https://school.example.org", sent["site"])
        assertEquals("bella", sent["login"])
        assertNull(rig.model.openForm)

        val payload = ModuleFormModel.payload(
            form.fields, mapOf("site" to "s", "login" to "l", "password" to ""), form.form?.key, "school", "portal_login", form.hub.me,
        )
        assertEquals("an empty sealed field is sent as \"\"", mapOf("site" to "s", "login" to "l", "password" to ""), payload)
    }

    @Test
    fun anAddressWithoutASchemeIsSentWithHttps() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "portal_login")
        form.type("site", " school.example.org ")
        form.type("login", "bella")
        form.type("password", "secret")
        submit(rig.model, form)
        val sent = rig.fake.receivedForms().last().request.values
        assertEquals("the module stores what the phone sends", "https://school.example.org", sent["site"])
        assertEquals("and the field shows it", "https://school.example.org", form.values["site"])
        assertEquals("other text is not touched", "bella", sent["login"])
        assertNull(rig.model.openForm)
        assertEquals("Login saved", rig.model.flash)
    }

    @Test
    fun aSealedAddressIsNormalisedBeforeItIsSealed() = runBlocking {
        val rig = ready()
        rig.fake.addFormField("school", "portal_login", field("site", SetupFieldType.Sealed, autocomplete = "url", required = true))
        val form = open(rig.model, "portal_login")
        form.type("site", "ipko.pl")
        form.type("login", "bella")
        form.type("password", "secret")
        form.submit()
        val sealed = rig.fake.receivedForms().last().request.values.getValue("site")
        assertTrue(sealed.startsWith("sealed.v1.test-only-key-1."))
        assertFalse(sealed.contains("ipko"))
        assertNull("a sealed value's plaintext leaves the field", form.values["site"])
    }

    @Test
    fun aSealedLoginIsAVisibleFieldAndOnlyPasswordsAreDots() = runBlocking {
        val rig = ready()
        rig.fake.addFormField("school", "portal_login", field("login", SetupFieldType.Sealed, autocomplete = "username", required = true))
        rig.fake.addFormField("school", "portal_login", field("token", SetupFieldType.Sealed))
        val form = open(rig.model, "portal_login")
        val secure = form.fields.associate {
            it.key to FieldSpec(it.key, it.key, it.type, it.required, it.autocomplete).isSecure
        }
        assertEquals("an address", false, secure["site"])
        assertEquals("sealed on send, typed as plain text", false, secure["login"])
        assertEquals(true, secure["password"])
        assertEquals("a plain sealed field is a secret", true, secure["token"])
    }

    @Test
    fun aRefusalShowsAtTheFieldItNames() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "portal_login")
        form.type("site", "http://school.example.org")
        form.type("login", "bella")
        form.type("password", "secret")
        val outcome = form.submit()
        assertEquals(ModuleFormModel.Outcome.Stays, outcome)
        rig.model.finish(form, outcome)
        assertEquals(ModuleFormModel.Problem("site", "That is not a web address."), form.problem)
        assertNull("the plaintext left the field when it was sent", form.values["password"])
        assertEquals("a text field keeps what was typed", "bella", form.values["login"])
        assertEquals(form, rig.model.openForm)
        assertNull(rig.model.flash)
    }

    @Test
    fun aRefusalAtAnUnknownFieldOrNoneShowsAboveTheFields() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "add_note")
        form.type("text", "x")
        rig.api.failSubmit.add(refused("Not today.", field = "color"))
        form.submit()
        assertEquals(ModuleFormModel.Problem(null, "Not today."), form.problem)
        form.type("when", "2026-12-11T19:00:00+01:00")
        form.submit()
        assertEquals(ModuleFormModel.Problem("when", "Pick a time in the future."), form.problem)
        assertEquals(2, form.problemCount)
    }

    @Test
    fun anExpiredKeyIsFetchedAgainAndTheFormSentOnce() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "portal_login")
        form.type("login", "bella")
        form.type("password", "secret")
        rig.fake.rotateFormKey()
        submit(rig.model, form)
        assertEquals("the form is read again for its new key", 2, rig.api.formReads)
        assertEquals("and sent once more", 2, rig.api.submits)
        val sent = rig.fake.receivedForms().last().request.values.getValue("password")
        assertTrue("sealed to the new key", sent.startsWith("sealed.v1.test-only-key-2."))
        assertEquals("Login saved", rig.model.flash)
        assertNull(rig.model.openForm)
    }

    @Test
    fun aSecondExpiredKeyStopsAndAsksToTypeAgain() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "portal_login")
        form.type("login", "bella")
        form.type("password", "secret")
        val expired = refused("The form expired. Send it again.", field = "password", code = "key_expired")
        rig.api.failSubmit.add(expired)
        rig.api.failSubmit.add(expired)
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals("resent once, never more", 2, rig.api.submits)
        assertEquals(ModuleFormModel.Problem("password", "The form expired. Send it again."), form.problem)
        assertNull("the sealed field is empty: type it again", form.values["password"])
        assertEquals("bella", form.values["login"])
    }

    @Test
    fun aFormReadAgainThatNowSealsToTheDeviceIsNotSent() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "portal_login")
        form.type("login", "bella")
        form.type("password", "secret")
        rig.api.failSubmit.add(refused("The form expired. Send it again.", field = "password", code = "key_expired"))
        rig.api.rewrite = { _, f -> f.copy(fields = f.fields.map { if (it.key == "password") it.copy(seal = "device") else it }) }
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(1, rig.api.submits)
        assertEquals(DeviceGate.HubCannot, form.gate)
    }

    @Test
    fun aBadKeySendsNothing() = runBlocking {
        val rig = ready()
        rig.api.rewrite = { _, f -> f.copy(key = SealKey("k", "RSA-OAEP-256", "AAAA")) }
        val form = open(rig.model, "portal_login")
        form.type("login", "bella")
        form.type("password", "x")
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(0, rig.api.submits)
        assertTrue(rig.fake.receivedForms().isEmpty())
        assertTrue(form.problem != null && form.problem?.field == null)
        assertNull(form.values["password"])
        assertThrows("no person, no label", SealException::class.java) {
            ModuleFormModel.payload(form.fields, mapOf("password" to "x"), form.form?.key, "school", "portal_login", null)
        }
        Unit
    }

    @Test
    fun aFormThatIsGoneClosesAndTheTabReadsAgain() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "add_note")
        form.type("text", "x")
        rig.fake.setModuleEnabled("school", false)
        val outcome = form.submit()
        assertTrue(outcome is ModuleFormModel.Outcome.Gone)
        val reads = rig.api.tabReads
        rig.model.finish(form, outcome)
        assertNull(rig.model.openForm)
        assertEquals(HubErrorCode.ModuleOff, (rig.model.error as? HubError)?.code)
        assertEquals(reads + 1, rig.api.tabReads)
    }

    @Test
    fun aFormTheModuleRefusesToOpenShowsItsSentence() = runBlocking {
        val rig = ready()
        rig.api.failForm = refused("This note is gone.")
        rig.model.chooseDocument(rig.model.screen!!.actions.first { it.id == "add_note" })
        val form = rig.model.openForm!!
        form.load()
        assertNull(form.form)
        assertEquals("This note is gone.", (form.loadError as? HubError)?.refusal)
    }

    @Test
    fun aClosedFormReadsTheTabAgainAndTwiceMore() = runBlocking {
        lateinit var api: FormApi
        val made = FamilyApp.make(stepUpFresh = true, client = { fake -> FormApi(fake).also { api = it } }).also { app = it }
        val model = ModuleTabModel("school", "Diary", made.hub, "en", afterConfirmation = listOf(1L, 1L))
        model.load()
        model.readAfterForm()
        assertEquals("no form closed yet", 1, api.tabReads)
        open(model, "add_note")
        model.closeForm()
        model.readAfterForm()
        assertEquals(4, api.tabReads)
        model.readAfterForm()
        assertEquals("once per closed form", 4, api.tabReads)
    }

    @Test
    fun aFormBeingSentTakesNoInput() = runBlocking {
        val rig = ready()
        rig.fake.addFormField("school", "note", field("who", SetupFieldType.People, options = people))
        val form = open(rig.model, "add_note")
        form.type("text", "Bring the slip")
        val gate = CompletableDeferred<Unit>()
        rig.api.gate = gate
        val sending = launch(start = CoroutineStart.UNDISPATCHED) { form.submit() }
        assertTrue(form.saving)
        assertFalse("no second send", form.canSubmit)
        form.type("text", "typed too late")
        form.toggle("p1", form.fields.first { it.key == "who" })
        assertEquals("Bring the slip", form.values["text"])
        assertEquals("", form.values["who"])
        gate.complete(Unit)
        sending.join()
        assertFalse(form.saving)
    }

    @Test
    fun aRequestTheHubCallsWrongShowsAProblemAndReadsTheFormAgain() = runBlocking {
        val rig = ready()
        val form = open(rig.model, "add_note")
        form.type("text", "x")
        rig.api.failSubmit.add(HubError(HubErrorCode.Invalid, 400, "for the logs only"))
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(2, rig.api.formReads)
        assertNull(form.problem?.field)
        assertFalse("the hub's English is not shown", form.problem!!.text.contains("logs"))
        assertEquals("x", form.values["text"])
    }

    // The client rule

    @Test
    fun aFieldOfANewerContractIsNotDrawnAndNothingIsSent() = runBlocking {
        for (field in listOf(field("color", SetupFieldType.Other("color")), field("pin", SetupFieldType.Sealed, seal = "elsewhere"))) {
            val rig = ready()
            rig.fake.addFormField("school", "note", field)
            val form = open(rig.model, "add_note")
            form.type("text", "x")
            assertFalse(form.isDrawable)
            assertFalse(form.canSubmit)
            assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
            assertEquals(0, rig.api.submits)
            assertTrue(rig.fake.receivedForms().isEmpty())
            app?.close()
        }
    }

    @Test
    fun aFormSealedToTheDeviceOnAHubWithoutConfirmationsIsNotSent() = runBlocking {
        val rig = ready()
        rig.fake.addFormField("school", "portal_login", field("password", SetupFieldType.Sealed, seal = "device"))
        val form = open(rig.model, "portal_login")
        form.type("login", "bella")
        form.type("password", "secret")
        assertEquals(DeviceGate.HubCannot, form.gate)
        assertFalse(form.canSubmit)
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(0, rig.api.submits)
    }

    // The newer types

    private val people = listOf(FormOption("p1", "Alice"), FormOption("p2", "Bob"), FormOption("p3", "Carol"))

    @Test
    fun aPrefillOfTheNewTypesNamesOnlyWhatIsOffered() = runBlocking {
        val rig = ready()
        val add = { f: FormField -> rig.fake.addFormField("school", "note", f) }
        add(field("icon", SetupFieldType.Emoji, value = "🥛"))
        add(field("body", SetupFieldType.Textarea, value = "a\nb"))
        add(field("kind", SetupFieldType.Choice, value = "zz", options = listOf(FormOption("a", "A"))))
        add(field("who", SetupFieldType.People, value = "p3,zz,p1", options = people))
        add(field("code", SetupFieldType.Text, value = "ABCD", pins = "receiver"))
        val form = open(rig.model, "add_note")
        assertEquals("🥛", form.values["icon"])
        assertEquals("a\nb", form.values["body"])
        assertEquals("", form.values["kind"])
        assertEquals("in the options' order", "p1,p3", form.values["who"])
        assertEquals("a receiver's code is never prefilled", "", form.values["code"])
        val who = form.fields.first { it.key == "who" }
        form.toggle("p2", who)
        assertEquals("p1,p2,p3", form.values["who"])
        form.toggle("p1", who)
        assertEquals("p2,p3", form.values["who"])
    }

    @Test
    fun aTextAreaPastItsLimitIsNotSent() = runBlocking {
        val rig = ready()
        rig.fake.addFormField("school", "note", field("body", SetupFieldType.Textarea))
        val form = open(rig.model, "add_note")
        form.type("text", "x")
        form.type("body", "я".repeat(4001))
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(setOf("body"), form.tooLong)
        assertEquals(0, rig.api.submits)
        form.type("body", "я".repeat(4000))
        form.submit()
        assertEquals(1, rig.api.submits)
    }
}
