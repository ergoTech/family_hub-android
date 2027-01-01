package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FieldRule
import familyhub.hubkit.tabs.FormDevice
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The hub's client of a form's test: counts the submits, fails them and changes the forms as told. */
internal class SealedFormApi(private val fake: FakeHub) : HubApi by fake {
    var submits = 0
    val failSubmit = ArrayDeque<Throwable>()

    /** Runs as a submit reaches the hub, before its answer. */
    var onSubmit: () -> Unit = {}

    /** Changes each form the hub answers. */
    var rewrite: (ModuleForm) -> ModuleForm = { it }

    override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm =
        rewrite(fake.form(moduleId, formId, language, opener))

    override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult {
        submits++
        onSubmit()
        failSubmit.removeFirstOrNull()?.let { throw it }
        return fake.submitForm(moduleId, formId, language, request)
    }
}

internal fun formField(
    key: String,
    type: SetupFieldType,
    autocomplete: String? = null,
    required: Boolean = false,
    seal: String? = null,
    value: String? = null,
) = FormField(
    key, LocalizedText(mapOf("en" to key)), type, required = required, autocomplete = autocomplete, seal = seal, value = value,
)

internal fun formRefused(message: String, field: String? = null, code: String? = null) = HubError(
    HubErrorCode.FormRefused, 422, message,
    details = JsonObject(listOfNotNull(field?.let { "field" to JsonPrimitive(it) }, code?.let { "code" to JsonPrimitive(it) }).toMap()),
)

/**
 * A module's form with a field sealed to the device (`fh:docs/CONTRACT.md`, "Sealed to the device") on FakeHub's school
 * diary with "Save a login": drawn only when this phone's keys are among the ones the hub lists with the form, sent with a
 * bundle sealed to this phone's own key and without the password in `values`, and the saved login then opened by this phone
 * in a confirmation for the receiver. The cases of `fh:ios/FamilyHubTests/ModuleTabs/DeviceFormModelTests.swift`
 * (family-hub v1.23.0).
 */
class DeviceFormModelTest {
    private lateinit var app: ConfirmPhone
    private lateinit var api: SealedFormApi
    private lateinit var tab: ModuleTabModel

    @After
    fun close() = app.close()

    private suspend fun ready(keys: Boolean = true, confirm: Boolean = true) {
        app = ConfirmPhone(keys = keys, client = { fake -> SealedFormApi(fake).also { api = it } }, confirm = confirm)
        app.fake.offerSavedLogins()
        tab = ModuleTabModel("school", "Diary", app.hub, "en")
        tab.load()
    }

    /** Opens "Save a login" and reads the form. */
    private suspend fun open(): ModuleFormModel {
        tab.chooseDocument(tab.screen!!.actions.first { it.id == "save_login" })
        return tab.openForm!!.also {
            it.load()
            assertNotNull("${it.loadError}", it.form)
        }
    }

    private fun fill(form: ModuleFormModel, site: String = SITE) {
        form.type("site", site)
        form.type("login", LOGIN)
        form.type("password", PASSWORD)
    }

    private suspend fun submit(form: ModuleFormModel) = form.submit().also { tab.finish(form, it) }

    /** "Log in" of the saved login, approved for the receiver: what reached it. */
    private suspend fun logIn(): FakeResult {
        val row = tab.screen!!.sections.flatMap { it.rows }.first { it.section == "logins" && it.id == "k1" }
        app.confirms.closeSheet()
        tab.choose(row.actions.first { it.id == "log_in" }, row)
        app.confirms.closeSheet()
        val sheet = app.tap()
        sheet.approve()
        sheet.trust()
        assertEquals(ConfirmSheetModel.Phase.Done(ConfirmSheetModel.Outcome.Sent("Mac (Paseo)")), sheet.phase)
        val envelope = app.result(sheet).also { assertTrue(it.state == "approved" && it.signed) }.envelope!!
        return FakeResult(row, envelope.values, envelope.bound)
    }

    private class FakeResult(val row: TabScreen.Row, val values: Map<String, String>, val bound: Map<String, String>)

    // Keys present

    @Test
    fun withThisPhonesKeysTheFormIsDrawnAndSentAsABundle() = runBlocking {
        ready()
        val record = app.record()!!
        val form = open()
        assertEquals(listOf(record.agreeKid), form.form!!.device!!.agree)
        assertEquals(DeviceGate.Ready, form.gate)
        assertTrue(form.isDrawn)
        assertEquals(listOf(false, false, true, false), form.fields.map { it.sealsToDevice })
        assertEquals(listOf("url", "username", "current-password", null), form.fields.map { it.autocomplete })
        assertFalse("the required fields are empty", form.canSubmit)
        fill(form)
        assertTrue(form.canSubmit)

        submit(form)
        assertNull("the module took it: the form closes", tab.openForm)
        assertEquals("the plaintext left the field", "", form.values["password"].orEmpty())
        val posted = app.fake.receivedForms().last().request
        assertEquals("the password never in values", mapOf("site" to SITE, "login" to LOGIN, "alias" to ""), posted.values)
        val bundle = posted.bundle!!
        assertEquals(record.agreeKid, DeviceBundle.parse(bundle).kid)
        assertFalse("sealed", "correct" in bundle)
        assertEquals("sealing to this phone's own key asks nothing", 0, app.prompts.size + app.software.openers.size)

        // The module names the bundle in a confirmation; this phone opens it and hands the values to the receiver.
        val sent = logIn()
        assertEquals("login.example.com" to LOGIN, sent.row.title to sent.row.subtitle)
        assertEquals(mapOf("password" to PASSWORD), sent.values)
        assertEquals(mapOf("site" to SITE, "login" to LOGIN), sent.bound)
    }

    @Test
    fun theAddressBoundInTheBundleIsTheOneTheModuleStores() = runBlocking {
        ready()
        val form = open()
        fill(form, site = "login.example.com")
        submit(form)
        assertEquals(SITE, app.fake.receivedForms().last().request.values["site"])
        assertEquals("bound with its scheme", SITE, logIn().bound["site"])
    }

    @Test
    fun aBundleTooLargeIsMarkedAtTheFieldAndNothingIsSent() = runBlocking {
        ready()
        val form = open()
        fill(form)
        form.type("password", "x".repeat(2100))
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(setOf("password"), form.tooLong)
        assertEquals("what was not sent stays typed", 2100, form.values["password"]!!.length)
        assertEquals(0, api.submits)
    }

    /** An optional value that left with a failed submit is not dropped from the next one. */
    @Test
    fun anOptionalValueThatWasNotSavedIsAskedForAgain() = runBlocking {
        ready()
        app.fake.addFormField("school", "add", formField("totp", SetupFieldType.Sealed, seal = FieldRule.DEVICE_SEAL))
        val form = open()
        fill(form)
        assertTrue("it may stay empty", form.canSubmit)
        form.type("totp", "JBSW")
        api.failSubmit += java.io.IOException("offline")
        form.submit()
        form.type("password", PASSWORD)
        assertFalse(form.canSubmit)
        form.type("totp", "JBSW")
        assertTrue(form.canSubmit)
    }

    // Keys absent or not the hub's

    @Test
    fun withoutKeysTheFormAsksForConfirmationsFirstAndSendsNothing() = runBlocking {
        ready(keys = false)
        val form = open()
        assertEquals(FormDevice(emptyList()), form.form!!.device)
        assertEquals(DeviceGate.NeedsKeys, form.gate)
        fill(form)
        assertFalse(form.canSubmit)
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(0, api.submits)

        // Turned on in «Notifications and calls»; back at the form, it is read again and drawn.
        app.turnOn()
        form.load()
        assertEquals(DeviceGate.Ready, form.gate)
        assertEquals("what was typed stays", SITE, form.values["site"])
        assertTrue(form.canSubmit)
    }

    @Test
    fun keysTheHubDoesNotListAreNotUsed() = runBlocking {
        ready()
        val old = app.record()!!
        // New keys the hub was never told of: it still lists the old key id.
        app.phone.makeKeys(app.origin, app.fake.viewerId()!!, "test")
        assertNotEquals(old.agreeKid, app.record()!!.agreeKid)
        val form = open()
        assertEquals(listOf(old.agreeKid), form.form!!.device!!.agree)
        assertEquals(DeviceGate.NeedsKeys, form.gate)
        fill(form)
        assertFalse(form.canSubmit)
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(0, api.submits)
    }

    /** What is sealed to a lost key never opens again: iOS cannot tell, Android can. */
    @Test
    fun keysThatAreLostAreNotUsed() = runBlocking {
        ready()
        app.software.lost += app.record()!!.alias
        assertEquals(DeviceGate.NeedsKeys, open().gate)

        // Lost while the person typed: nothing is sent, and the form says what to do.
        app.turnOn()
        val form = open()
        fill(form)
        app.software.lost += app.record()!!.alias
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(DeviceGate.NeedsKeys, form.gate)
        assertEquals(0, api.submits)
    }

    /** What was typed to be sealed to the module does not stay when that field comes back as a plain one, or goes and returns. */
    @Test
    fun aTypedSecretIsNotCarriedIntoAnotherKindOfField() = runBlocking {
        for (went in listOf(false, true)) {
            ready()
            app.fake.addFormField("school", "add", formField("pin", SetupFieldType.Sealed))
            val form = open()
            fill(form)
            form.type("pin", "1234")
            val sealedPin = form.fields.first { it.key == "pin" }
            // The keys are lost meanwhile: nothing is sent, and the form is read again.
            app.software.lost += app.record()!!.alias
            val plain = formField("pin", SetupFieldType.Text)
            api.rewrite = { f -> f.copy(fields = f.fields.filter { it.key != "pin" } + listOfNotNull(plain.takeIf { !went })) }
            assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
            assertEquals(DeviceGate.NeedsKeys, form.gate)
            api.rewrite = { f -> f.copy(fields = f.fields.map { if (it.key == "pin") plain else it }) }
            app.turnOn()
            form.load()
            assertEquals(SetupFieldType.Text, form.fields.first { it.key == "pin" }.type)
            assertEquals("", form.values["pin"].orEmpty())
            form.type(sealedPin, "12345")
            assertEquals("nor by its old input", "", form.values["pin"].orEmpty())
            assertEquals("what did not change stays", PASSWORD, form.values["password"])
            app.close()
        }
    }

    /** A module's own text is not sealed and signed as what the person entered. */
    @Test
    fun aFieldThatBecomesSealedToTheDeviceStartsEmpty() = runBlocking {
        ready()
        app.fake.addFormField("school", "add", formField("login", SetupFieldType.Text, value = "chosen by the module"))
        val form = open()
        assertEquals("chosen by the module", form.values["login"])
        app.fake.addFormField("school", "add", formField("login", SetupFieldType.Sealed, seal = FieldRule.DEVICE_SEAL))
        form.load()
        assertEquals("", form.values["login"].orEmpty())
        assertEquals(DeviceGate.Ready, form.gate)
    }

    @Test
    fun aHubWithoutConfirmationsCannotTakeTheForm() = runBlocking {
        ready(keys = false, confirm = false)
        val form = open()
        assertEquals(DeviceGate.HubCannot, form.gate)
        fill(form)
        assertFalse(form.canSubmit)
    }

    @Test
    fun theGateFollowsTheHubAndTheKeys() = runBlocking {
        ready()
        val own = app.record()!!.agreeKid
        val fields = listOf(
            formField("site", SetupFieldType.Text),
            formField("password", SetupFieldType.Sealed, seal = FieldRule.DEVICE_SEAL),
        )
        val title = LocalizedText(mapOf("en" to "Add"))
        fun gate(agree: List<String>?, confirm: Boolean = true, key: String? = own) =
            DeviceGate.of(ModuleForm("add", title, fields = fields, device = agree?.let(::FormDevice)), confirm, key)
        assertEquals(DeviceGate.Ready, gate(listOf(own, "other")))
        assertEquals("another key", DeviceGate.NeedsKeys, gate(listOf("other")))
        assertEquals(DeviceGate.NeedsKeys, gate(emptyList()))
        assertEquals(DeviceGate.NeedsKeys, gate(listOf(own), key = null))
        assertEquals("a hub before such forms", DeviceGate.HubCannot, gate(null))
        assertEquals(DeviceGate.HubCannot, gate(listOf(own), confirm = false))
        assertNull(DeviceGate.of(ModuleForm("n", title, fields = fields.take(1)), false, null))
    }

    // The hub's refusals

    @Test
    fun aHubThatDroppedThisPhoneRefusesAndTheFormAsksAgain() = runBlocking {
        ready()
        val form = open()
        fill(form)
        app.fake.deleteDevice(app.record()!!.deviceId)
        submit(form)
        assertEquals(ModuleFormModel.Problem(null, app.hub.text(R.string.setup_error_generic)), form.problem)
        assertEquals("read again: the hub lists no key of this phone now", DeviceGate.NeedsKeys, form.gate)
        assertEquals("typed again after the refusal", "", form.values["password"].orEmpty())
        assertEquals("the form stays", form, tab.openForm)
    }

    @Test
    fun deviceRequiredIsSaidAboveTheFieldsAndTheFormStays() = runBlocking {
        ready()
        val form = open()
        fill(form)
        api.failSubmit += HubError(HubErrorCode.DeviceRequired, 403, "only the Family Hub app fills this form in")
        submit(form)
        assertEquals(ModuleFormModel.Problem(null, app.hub.text(R.string.setup_error_generic)), form.problem)
        assertEquals(form, tab.openForm)
        assertTrue(app.fake.receivedForms().isEmpty())
    }

    @Test
    fun keyExpiredOnAFormWithBothSealsReadsAgainAndSealsOnceMore() = runBlocking {
        ready()
        app.fake.addFormField("school", "add", formField("pin", SetupFieldType.Sealed))
        val form = open()
        assertNotNull("a module key for the field sealed to it", form.form!!.key)
        fill(form)
        form.type("pin", "1234")
        api.failSubmit += formRefused("Expired.", field = "pin", code = "key_expired")
        submit(form)
        assertNull("sent once more with the new key, and taken", tab.openForm)
        assertEquals(2, api.submits)
        val posted = app.fake.receivedForms().last().request
        assertNull(posted.values["password"])
        assertTrue(posted.values.getValue("pin").startsWith("sealed.v1."))
        assertEquals(app.record()!!.agreeKid, DeviceBundle.parse(posted.bundle!!).kid)
    }

    /** The form read again for the key seals another field to the device: what the person typed there is not sent as plain. */
    @Test
    fun keyExpiredWithAnotherFieldSealedToTheDeviceIsNotSentAgain() = runBlocking {
        ready()
        val form = open()
        fill(form)
        api.failSubmit += formRefused("Expired.", code = "key_expired")
        api.onSubmit = {
            app.fake.addFormField("school", "add", formField("login", SetupFieldType.Sealed, seal = FieldRule.DEVICE_SEAL))
        }
        submit(form)
        assertEquals(1, api.submits)
        assertEquals("Expired.", form.problem?.text)
        assertEquals(form, tab.openForm)
    }

    // A form that changed

    @Test
    fun aFieldOnceSealedToTheDeviceThatComesBackWeakenedIsRefused() = runBlocking {
        for ((type, seal) in listOf(SetupFieldType.Secret to null, SetupFieldType.Sealed to "module", SetupFieldType.Text to null)) {
            ready()
            assertTrue(open().let { it.weakened.isEmpty() && it.gate == DeviceGate.Ready })

            // The hub, or a release of the module, serves the same form with the password not sealed to this phone.
            app.fake.addFormField("school", "add", formField("password", type, "current-password", required = true, seal = seal))
            val form = open()
            assertEquals("$type", listOf("password"), form.weakened)
            assertFalse(form.isDrawn)
            fill(form)
            assertFalse(form.canSubmit)
            assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
            assertEquals("nothing was sent", 0, api.submits)
            app.close()
        }
    }

    /** The same while the form is open: a later read does not bring the typed password into another kind of field. */
    @Test
    fun aFormThatWeakensBetweenItsReadsIsNotSent() = runBlocking {
        ready()
        val form = open()
        fill(form)
        api.failSubmit += formRefused("Expired.", code = "key_expired")
        api.onSubmit = { app.fake.addFormField("school", "add", formField("password", SetupFieldType.Secret)) }
        submit(form)
        assertEquals(1, api.submits)
        assertEquals(listOf("password"), form.weakened)
    }

    @Test
    fun theFormIsRememberedPerHubAndForgottenWithIt() = runBlocking {
        ready()
        open()
        assertEquals(setOf("password"), app.phone.formSeals.fields(app.origin, "school", "add"))
        app.phone.forget(app.origin)
        assertTrue(app.phone.formSeals.fields(app.origin, "school", "add").isEmpty())
    }

    @Test
    fun aFormNeverSeenSealedIsNotRefused() = runBlocking {
        ready()
        app.fake.addFormField("school", "add", formField("password", SetupFieldType.Secret, required = true))
        val form = open()
        assertTrue(form.weakened.isEmpty())
        assertNull(form.gate)
        assertTrue(form.isDrawn)
    }

    private companion object {
        const val SITE = "https://login.example.com"
        const val LOGIN = "alice@example.com"
        const val PASSWORD = "correct horse battery staple"
    }
}
