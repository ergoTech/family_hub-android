package familyhub.app.model

import familyhub.app.R
import familyhub.app.model.ModuleFormModel.PrefillFallback
import familyhub.app.model.ModuleFormModel.SealedMode
import familyhub.app.model.ModuleFormModel.SealedPrompt
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.FormMasks
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FieldRule
import familyhub.hubkit.tabs.FormDevice
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app of a person with a login saved on this phone, whose "Edit" form offers its bundle. */
internal class SavedLoginRig(
    offer: FakeHub.PrefillOffer = FakeHub.PrefillOffer.REAL,
    /** The form this login was saved with left its record: the login drawn in clear, the password masked. */
    seen: Boolean = true,
    secrets: Map<String, String> = SECRETS,
    masks: FormMasks = FormMasks(),
) {
    lateinit var api: SealedFormApi
        private set
    val app = ConfirmPhone(client = { fake -> SealedFormApi(fake).also { api = it } }, masks = masks)
    val fake get() = app.fake

    /** How many prompts opened a bundle; none of them unlocks the signing key. */
    val asked: Int get() = app.software.openers.size.also { assertEquals("no signing key", 0, app.prompts.size) }

    init {
        fake.offerSavedLogins()
        fake.offerPrefill(offer)
        for (form in listOf("add", "edit")) {
            fake.addFormField("school", form, device("login", "username"))
            fake.addFormField("school", form, device("password", "current-password"))
        }
        val record = app.record()!!
        fake.seedSavedLogin(TEXT, app.phone.sealBundle(OpenedBundle(secrets, TEXT), record, binding("add"))!!)
        if (seen) app.phone.formMasks.read(setOf("login", "password"), setOf("password"), app.origin, "school")
    }

    fun device(key: String, autocomplete: String) =
        formField(key, SetupFieldType.Sealed, autocomplete, seal = FieldRule.DEVICE_SEAL)

    fun binding(form: String) = app.hub.me!!.let { BundleBinding(app.origin.string, "school", it.account.id, it.person.id, form) }

    fun form() = ModuleFormModel("school", "edit", TabActionRequest("logins", "k1", "edit"), "Edit", app.hub, "en")

    suspend fun loaded(): ModuleFormModel = form().also {
        it.load()
        assertNotNull("${it.loadError}", it.form)
    }

    suspend fun opened(): ModuleFormModel = loaded().also { assertEquals(SealedMode.Prefilled, it.sealedMode) }

    companion object {
        val TEXT = mapOf("site" to "https://login.example.com", "alias" to "example")
        val SECRETS = mapOf("login" to "alice@example.com", "password" to "correct horse battery staple")
    }
}

/**
 * The sealed prefill in the app (`fh:docs/CONTRACT.md`, "Sealed prefill"): a login this phone saved and its "Edit" form. One
 * prompt fills it; every fallback is visible and asks no prompt where none can help; the opened values are masked by the
 * phone's own record, covered when the app is not in front, wiped when it leaves the screen and on every dismissal, tied to
 * the form's schema, and restored only after a module's refusal. The cases of
 * `fh:ios/FamilyHubTests/ModuleTabs/SealedPrefillAppTests.swift` (family-hub v1.23.0); its 60 seconds in the background and
 * their check have no counterpart here, as the values go at once.
 */
class SealedPrefillAppTest {
    private val rigs = mutableListOf<SavedLoginRig>()

    @After
    fun close() = rigs.forEach { it.app.close() }

    private fun rig(
        offer: FakeHub.PrefillOffer = FakeHub.PrefillOffer.REAL,
        seen: Boolean = true,
        secrets: Map<String, String> = SavedLoginRig.SECRETS,
        masks: FormMasks = FormMasks(),
    ) = SavedLoginRig(offer, seen, secrets, masks).also { rigs += it }

    private fun ModuleFormModel.field(key: String): FormField = fields.first { it.key == key }

    private fun assertWiped(form: ModuleFormModel) {
        for (key in listOf("login", "password")) assertEquals(key, "", form.values[key].orEmpty())
        // What the fields held at first is wiped too: nothing differs from it, and no secret is kept to compare with.
        assertFalse("correct horse" in form.values.toString())
    }

    private val secrets = SavedLoginRig.SECRETS
    private val text = SavedLoginRig.TEXT

    // Filling

    @Test
    fun onePromptFillsTheFieldsNextToTheTextTheyWereSealedWith() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        assertEquals("one prompt", 1, rig.asked)
        assertEquals(secrets + text, form.values)
        assertFalse("nothing changed yet", form.canSubmit)
        assertFalse(form.isDirty)
    }

    /** The prompt names the module as the hub's account does, never with a title the module gave its tab. */
    @Test
    fun thePromptNamesTheHubsModule() = runBlocking {
        val rig = rig()
        rig.opened()
        val name = ConfirmFormat.moduleLabel(rig.app.hub.listedName("school")!!, "school")
        assertEquals(rig.app.hub.text(R.string.ios_forms_prefill_reason, name), rig.app.software.openers.single())
    }

    @Test
    fun everySaveInPrefilledModeSealsAFreshBundleForTheFormOpened() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.type("alias", "work")
        assertTrue(form.canSubmit)
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        val posted = rig.fake.receivedForms().last().request
        assertTrue("login" !in posted.values && "password" !in posted.values)
        val record = rig.app.record()!!
        val again = rig.app.phone.openBundle(posted.bundle!!, record, rig.binding("edit"), "test")
        assertEquals(secrets, again.values)
        assertEquals(mapOf("site" to text["site"], "alias" to "work"), again.bound)
    }

    @Test
    fun theSubmitWaitsWhileEverySealedFieldIsEmpty() = runBlocking {
        val form = rig().opened()
        form.type("alias", "work")
        form.type("login", "")
        form.type("password", "")
        assertFalse("no bundle would mean keep: a form that looks emptied must not keep", form.canSubmit)
        form.type("password", "new one")
        assertFalse("the emptied login would be dropped: all or none", form.canSubmit)
        form.type("login", "alice@example.com")
        assertTrue(form.canSubmit)
    }

    // Fallbacks

    @Test
    fun aBundleThisPhoneCannotUseFallsBackWithNoPrompt() = runBlocking {
        for ((offer, why) in listOf(
            FakeHub.PrefillOffer.OTHER to PrefillFallback.Other,
            FakeHub.PrefillOffer.GONE to PrefillFallback.Gone,
            FakeHub.PrefillOffer.FORGED to PrefillFallback.Fail,
        )) {
            val rig = rig(offer)
            val form = rig.loaded()
            assertEquals(SealedMode.Fallback(why), form.sealedMode)
            assertEquals("nothing a prompt could open", 0, rig.asked)
            assertWiped(form)
            assertEquals(SealedPrompt.Unchanged, form.sealedPrompt(form.field("password")))
            assertFalse(form.canOpenAgain)
            assertNotNull("the keys stay", rig.app.record())
        }
    }

    @Test
    fun aBundleWhoseTextDiffersFallsBackAfterItsPrompt() = runBlocking {
        val rig = rig(FakeHub.PrefillOffer.MISMATCH)
        val form = rig.loaded()
        assertEquals(SealedMode.Fallback(PrefillFallback.Mismatch), form.sealedMode)
        assertEquals(1, rig.asked)
        assertWiped(form)
    }

    @Test
    fun aCancelledPromptFallsBackAndTheFirstBundleCanBeTriedAgain() = runBlocking {
        val rig = rig()
        rig.app.software.failure = DeviceKeyError.CANCELLED
        val form = rig.loaded()
        assertEquals(SealedMode.Fallback(PrefillFallback.Cancel), form.sealedMode)
        assertWiped(form)
        rig.app.software.failure = null
        form.openAgain()
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        assertEquals(secrets["password"], form.values["password"])
    }

    @Test
    fun aPromptThatFailsSaysWhyAndKeepsTheKeys() = runBlocking {
        for ((error, why) in listOf(
            DeviceKeyError.INVALIDATED to PrefillFallback.Gone,
            DeviceKeyError.NOT_ENROLLED to PrefillFallback.Gone,
            DeviceKeyError.FAILED to PrefillFallback.Fail,
        )) {
            val rig = rig()
            rig.app.software.failure = error
            val form = rig.loaded()
            assertEquals("$error", SealedMode.Fallback(why), form.sealedMode)
            assertWiped(form)
            assertNotNull(rig.app.record())
        }
    }

    @Test
    fun inAFallbackTheSealedFieldsAreAllOrNone() = runBlocking {
        val form = rig(FakeHub.PrefillOffer.OTHER).loaded()
        form.type("alias", "work")
        assertTrue("all empty: the module keeps them", form.canSubmit)
        form.type("password", "only the password")
        assertFalse("one alone would replace the stored login whole", form.canSubmit)
        assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("login")))
        form.type("login", "alice@example.com")
        assertTrue(form.canSubmit)
    }

    /** Blanks are a value in a bundle: alone they would replace the stored login with nothing. */
    @Test
    fun blanksAloneReplaceNothing() = runBlocking {
        for (offer in listOf(FakeHub.PrefillOffer.OTHER, FakeHub.PrefillOffer.NONE)) {
            val form = rig(offer).loaded()
            form.type("alias", "work")
            form.type("password", "  ")
            assertFalse("$offer", form.canSubmit)
            assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("login")))
            form.type("password", "")
            assertTrue(form.canSubmit)
        }
        // The same in a form with one such field.
        val single = rig(FakeHub.PrefillOffer.NONE)
        single.fake.addFormField("school", "edit", formField("login", SetupFieldType.Text))
        single.app.phone.formSeals.deleteAll(single.app.origin)
        val form = single.loaded()
        form.type("password", "  ")
        assertFalse(form.canSubmit)
        form.type("password", "new one")
        assertTrue(form.canSubmit)
    }

    /** New values that left with a failed submit are asked for again: without them the old ones would be kept unseen. */
    @Test
    fun valuesThatWereNotSavedAreAskedForAgain() = runBlocking {
        for (offer in listOf(FakeHub.PrefillOffer.OTHER, FakeHub.PrefillOffer.NONE)) {
            val rig = rig(offer)
            val form = rig.loaded()
            form.type("alias", "work")
            form.type("login", "new@example.com")
            form.type("password", "new one")
            rig.api.failSubmit += java.io.IOException("offline")
            assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
            assertWiped(form)
            assertFalse("$offer", form.canSubmit)
            assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("password")))
            assertTrue(form.asksUnsaved)
            form.type("login", "new@example.com")
            form.type("password", "new one")
            assertFalse(form.asksUnsaved)
            assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        }
    }

    /** What the person changed comes back empty after the values are opened again, whichever way it was lost. */
    @Test
    fun aChangedValueThatWasLostIsNotReplacedByTheOldOne() = runBlocking {
        val lose = listOf<suspend (SavedLoginRig, ModuleFormModel) -> Unit>(
            { rig, form ->
                rig.api.failSubmit += java.io.IOException("offline")
                form.submit()
            },
            { _, form ->
                form.leaveScreen()
                form.enterFront()
            },
        )
        for (lost in lose) {
            val rig = rig()
            val form = rig.opened()
            form.type("alias", "work")
            form.type("password", "new one")
            lost(rig, form)
            form.openAgain()
            assertEquals(SealedMode.Prefilled, form.sealedMode)
            assertEquals("not changed: as it was", secrets["login"], form.values["login"])
            assertEquals("", form.values["password"].orEmpty())
            assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("password")))
            assertFalse(form.canSubmit)
            form.type("password", "new one")
            assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
            val sent = rig.fake.receivedForms().last().request.bundle!!
            val opened = rig.app.phone.openBundle(sent, rig.app.record()!!, rig.binding("edit"), "test")
            assertEquals(secrets + ("password" to "new one"), opened.values)
        }
    }

    @Test
    fun whatWasTypedAfterACancelledPromptStaysWhenTheRestIsOpened() = runBlocking {
        val rig = rig()
        rig.app.software.failure = DeviceKeyError.CANCELLED
        val form = rig.loaded()
        form.type("password", "new one")
        rig.app.software.failure = null
        form.openAgain()
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        assertEquals(mapOf("login" to secrets["login"], "password" to "new one"), form.values.filterKeys { it in secrets })
        assertTrue(form.canSubmit)
    }

    @Test
    fun aNewValueOfAFieldStoredEmptyIsAskedForAgainToo() = runBlocking {
        val rig = rig(secrets = mapOf("login" to "alice@example.com"))
        val form = rig.opened()
        form.type("alias", "work")
        form.type("password", "first one")
        rig.api.failSubmit += java.io.IOException("offline")
        form.submit()
        form.openAgain()
        assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("password")))
        assertFalse(form.canSubmit)
    }

    /** Asked again, the person may decide that a field stored empty stays so. */
    @Test
    fun aLostValueOfAFieldStoredEmptyMayBeClearedAgain() = runBlocking {
        val rig = rig(secrets = mapOf("login" to "alice@example.com"))
        val form = rig.opened()
        form.type("alias", "work")
        form.type("password", "first one")
        form.leaveScreen()
        form.enterFront()
        form.openAgain()
        assertFalse(form.canSubmit)
        form.type("password", "second one")
        form.type("password", "")
        assertNull(form.sealedPrompt(form.field("password")))
        assertTrue(form.canSubmit)
    }

    @Test
    fun aValuePutBackAfterItWasLostIsNotAskedForAgain() = runBlocking {
        val form = rig().opened()
        form.type("password", "new one")
        form.leaveScreen()
        form.enterFront()
        form.openAgain()
        assertEquals("", form.values["password"].orEmpty())
        form.type("password", secrets.getValue("password"))
        form.leaveScreen()
        form.enterFront()
        form.openAgain()
        assertEquals(secrets["password"], form.values["password"])
    }

    /** The module refused, and the values came back: the person changes their mind, and nothing is asked for. */
    @Test
    fun aValuePutBackAfterARefusalIsNotAskedForAgain() = runBlocking {
        val form = rig().opened()
        form.type("alias", "taken")
        form.type("password", "new one")
        form.submit()
        assertEquals("new one", form.values["password"])
        form.type("password", secrets.getValue("password"))
        form.leaveScreen()
        form.enterFront()
        form.openAgain()
        assertEquals(secrets["password"], form.values["password"])
        assertNull(form.sealedPrompt(form.field("password")))
    }

    /** Values the person did not change are never asked for, in whatever the form falls back to. */
    @Test
    fun anUnchangedValueIsNotAskedForAgain() = runBlocking {
        fun assertKept(form: ModuleFormModel, why: PrefillFallback) {
            assertEquals(SealedMode.Fallback(why), form.sealedMode)
            assertEquals(SealedPrompt.Unchanged, form.sealedPrompt(form.field("password")))
            assertTrue("the text alone is saved", form.canSubmit)
            assertFalse(form.asksUnsaved)
        }
        // The keys are gone when the values are opened again.
        val gone = rig()
        val first = gone.opened()
        first.type("alias", "work")
        gone.api.failSubmit += java.io.IOException("offline")
        first.submit()
        gone.app.software.failure = DeviceKeyError.INVALIDATED
        first.openAgain()
        assertKept(first, PrefillFallback.Gone)

        // The form read again after the failure has another schema.
        val changed = rig()
        val second = changed.opened()
        second.type("alias", "work")
        changed.api.failSubmit += HubError(HubErrorCode.Invalid, 400, "no")
        changed.api.onSubmit = { changed.fake.addFormField("school", "edit", formField("target", SetupFieldType.Text)) }
        second.submit()
        assertKept(second, PrefillFallback.Fail)
    }

    /** The module keeps what it stores, so even a required field may stay empty; no bundle goes out. */
    @Test
    fun inAFallbackEvenARequiredFieldMayStayEmpty() = runBlocking {
        val rig = rig(FakeHub.PrefillOffer.OTHER)
        rig.fake.addFormField("school", "edit", rig.device("password", "current-password").copy(required = true))
        val form = rig.loaded()
        form.type("alias", "work")
        assertTrue(form.canSubmit)
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        assertNull(rig.fake.receivedForms().last().request.bundle)
    }

    // Later reads (A1)

    @Test
    fun aLaterReadNeverFillsAndAChangedSchemaWipesAndFallsBack() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.load()
        assertEquals("the same schema: no second prompt", SealedMode.Prefilled to 1, form.sealedMode to rig.asked)
        rig.fake.addFormField("school", "edit", formField("target", SetupFieldType.Text))
        form.load()
        assertEquals(SealedMode.Fallback(PrefillFallback.Fail), form.sealedMode)
        assertWiped(form)
        assertEquals(1, rig.asked)
        assertFalse(form.canOpenAgain)
    }

    /**
     * Without keys at the first read nothing is opened, nor after they are made: the bundle is not for them. The form says
     * so, and even a required password may stay as it is stored.
     */
    @Test
    fun aFormReadAgainAfterNewKeysOpensNothingAndSaysWhy() = runBlocking {
        val rig = rig()
        rig.fake.addFormField("school", "edit", rig.device("password", "current-password").copy(required = true))
        rig.app.software.lost += rig.app.record()!!.alias
        val form = rig.loaded()
        assertEquals(DeviceGate.NeedsKeys to SealedMode.Plain, form.gate to form.sealedMode)
        rig.app.turnOn()
        form.load()
        assertEquals(DeviceGate.Ready to SealedMode.Fallback(PrefillFallback.Gone), form.gate to form.sealedMode)
        assertEquals(0, rig.asked)
        assertFalse(form.canOpenAgain)
        assertEquals(SealedPrompt.Unchanged, form.sealedPrompt(form.field("password")))
        form.type("alias", "work")
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        assertNull("the module keeps what it stores", rig.fake.receivedForms().last().request.bundle)
    }

    /** The same where another of the person's devices sealed it: that one can still open it. */
    @Test
    fun aFormReadAgainAfterNewKeysNamesTheOtherDevice() = runBlocking {
        val rig = rig(FakeHub.PrefillOffer.OTHER)
        // The fake makes another device for each read: this one stays.
        var listed: List<String>? = null
        rig.api.rewrite = { read ->
            val agree = read.device!!.agree + listed.orEmpty()
            if (listed == null) listed = agree
            read.copy(device = FormDevice(agree))
        }
        rig.app.software.lost += rig.app.record()!!.alias
        val form = rig.loaded()
        rig.app.turnOn()
        form.load()
        assertEquals(DeviceGate.Ready to SealedMode.Fallback(PrefillFallback.Other), form.gate to form.sealedMode)
        assertEquals(0, rig.asked)
    }

    /** The hub did not list this phone's key at first. Its own bundle could be opened now, but only a first read does that. */
    @Test
    fun aFormReadAgainWithTheSameKeysOpensNothingEither() = runBlocking {
        val rig = rig()
        rig.api.rewrite = { it.copy(device = FormDevice(emptyList())) }
        val form = rig.loaded()
        assertEquals(DeviceGate.NeedsKeys, form.gate)
        rig.api.rewrite = { it }
        form.load()
        assertEquals(DeviceGate.Ready to SealedMode.Fallback(PrefillFallback.Fail), form.gate to form.sealedMode)
        assertEquals(0, rig.asked)
        assertFalse(form.canOpenAgain)
    }

    @Test
    fun aModulesRefusalRestoresTheOpenedValuesWithNoReRead() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.type("alias", "taken")
        var during: Map<String, String> = emptyMap()
        rig.api.onSubmit = { during = form.values }
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertNull("out of the fields while it is sent", during["password"])
        assertEquals("alias", form.problem?.field)
        assertEquals("back for the next try", secrets["password"], form.values["password"])
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        form.type("alias", "free")
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
    }

    /** Only the module's own refusal brings them back; after anything else the person opens them again. */
    @Test
    fun noOtherFailureRestoresTheOpenedValues() = runBlocking {
        val failures = listOf(
            listOf(HubError(HubErrorCode.Invalid, 400, "no")),
            listOf(HubError(HubErrorCode.DeviceRequired, 403, "no")),
            listOf(java.io.IOException("offline")),
            // The form was read again in between: the second refusal is not of the form the values were opened into.
            listOf(formRefused("Expired.", code = "key_expired"), formRefused("No.", field = "alias")),
        )
        for (failure in failures) {
            val rig = rig()
            val form = rig.opened()
            form.type("alias", "work")
            rig.api.failSubmit += failure
            assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
            assertEquals("$failure", SealedMode.Locked, form.sealedMode)
            assertWiped(form)
            assertEquals("the text stays", "work", form.values["alias"])
            form.openAgain()
            assertEquals(SealedMode.Prefilled, form.sealedMode)
            assertEquals("work", form.values["alias"])
        }
    }

    /** The form read again for a new key has another schema: the opened values are not sent into it. */
    @Test
    fun keyExpiredWithAnotherSchemaSendsNothingMore() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.type("alias", "work")
        rig.api.failSubmit += formRefused("Expired.", code = "key_expired")
        rig.api.onSubmit = { rig.fake.addFormField("school", "edit", formField("target", SetupFieldType.Text)) }
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(1, rig.api.submits)
        assertEquals(SealedMode.Fallback(PrefillFallback.Fail), form.sealedMode)
        assertWiped(form)
    }

    // Masking

    @Test
    fun theRecordDecidesMaskingNotTheForm() = runBlocking {
        val form = rig().opened()
        assertTrue(form.forcesMask(form.field("password")))
        assertFalse("drawn in clear on every read here", form.forcesMask(form.field("login")))

        // A later form gives the password a username's hint: the record keeps it masked.
        val lying = rig()
        lying.fake.addFormField("school", "edit", lying.device("password", "username"))
        val unmasked = lying.opened()
        assertTrue("once masked, masked", unmasked.forcesMask(unmasked.field("password")))
    }

    @Test
    fun withNoRecordEveryOpenedValueIsMasked() = runBlocking {
        val form = rig(seen = false).opened()
        assertTrue(form.forcesMask(form.field("login")) && form.forcesMask(form.field("password")))
    }

    /** The record cannot be written: the field is not seen, so a later form that draws it in clear still masks it. */
    @Test
    fun aRecordThatCannotBeWrittenNeverUnmasksLater() = runBlocking {
        val rig = rig(seen = false, masks = FormMasks(File("/dev/null/form_masks.json")))
        val form = rig.opened()
        assertTrue(form.forcesMask(form.field("password")))
        rig.fake.addFormField("school", "edit", rig.device("password", "username"))
        val later = rig.opened()
        assertTrue(later.forcesMask(later.field("password")))
    }

    // Lifetime

    @Test
    fun notInFrontCoversAndTheScreenLeftWipesAndKeepsTextEdits() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.type("alias", "work")
        form.leaveFront()
        assertTrue(form.covered)
        form.enterFront()
        assertFalse(form.covered)
        assertEquals("only covered", secrets["password"], form.values["password"])

        val wipes = form.wipeCount
        form.leaveFront()
        form.leaveScreen()
        assertEquals(SealedMode.Locked, form.sealedMode)
        assertEquals("their inputs are made again", wipes + 1, form.wipeCount)
        assertWiped(form)
        assertEquals("work", form.values["alias"])
        form.enterFront()
        assertFalse("nothing is sent while they are locked", form.canSubmit)
        assertEquals(1, rig.asked)
        form.openAgain()
        assertEquals(2, rig.asked)
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        assertEquals("the text edit stays", "work", form.values["alias"])
        assertTrue(form.canSubmit)
    }

    /** What was typed went with the wipe: the form holds no difference any more, and closing it still asks. */
    @Test
    fun aNewValueThatWasWipedStillAsksBeforeClosing() = runBlocking {
        val form = rig().opened()
        form.leaveScreen()
        form.enterFront()
        assertFalse("nothing was changed", form.asksBeforeClosing)
        form.openAgain()
        form.type("password", "new one")
        form.leaveScreen()
        form.enterFront()
        assertFalse(form.isDirty)
        assertTrue(form.asksBeforeClosing)
        form.openAgain()
        form.type("password", secrets.getValue("password"))
        assertFalse("put back: nothing is lost", form.asksBeforeClosing)
    }

    /** An input drawn before the wipe says its text once more: a locked field takes none. */
    @Test
    fun anInputOfAWipedValueBringsNothingBack() = runBlocking {
        val form = rig().opened()
        form.leaveScreen()
        form.type(form.field("password"), "correct horse battery staple")
        assertWiped(form)

        // The same after a read with another schema, where the field takes input again.
        val rig = rig()
        val changed = rig.opened()
        val password = changed.field("password")
        val drawn = changed.wipeCount
        rig.fake.addFormField("school", "edit", formField("target", SetupFieldType.Text))
        changed.load()
        changed.type(password, "correct horse battery staple", drawn)
        assertWiped(changed)
        changed.type(password, "typed anew", changed.wipeCount)
        assertEquals("typed anew", changed.values["password"])
    }

    @Test
    fun aCancelledPromptOfALockedFormLeavesItLocked() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.leaveScreen()
        form.enterFront()
        rig.app.software.failure = DeviceKeyError.CANCELLED
        form.openAgain()
        assertEquals(SealedMode.Locked, form.sealedMode)
        assertTrue(form.canOpenAgain)
    }

    /** The app left the screen while the values were being sent: a refusal does not bring them back. */
    @Test
    fun aRefusalAfterTheScreenWasLeftRestoresNothing() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        form.type("alias", "taken")
        rig.api.onSubmit = { form.leaveScreen() }
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(SealedMode.Locked, form.sealedMode)
        assertWiped(form)
    }

    /** The prompt is up, and [meanwhile] happens before the person answers it. */
    private suspend fun whileAsked(rig: SavedLoginRig, form: ModuleFormModel, meanwhile: suspend () -> Unit) {
        val hold = CompletableDeferred<Unit>()
        rig.app.software.hold = hold
        kotlinx.coroutines.coroutineScope {
            val load = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { form.load() }
            assertEquals(SealedMode.Opening, form.sealedMode)
            assertFalse(form.canSubmit)
            meanwhile()
            rig.app.software.hold = null
            hold.complete(Unit)
            load.join()
        }
    }

    /** The form arrived while the app was away: no prompt could show, and the person can ask for it once back. */
    @Test
    fun aFormThatArrivesOffTheScreenAsksNothingAndCanBeOpenedLater() = runBlocking {
        val rig = rig()
        val form = rig.form()
        form.leaveScreen()
        form.load()
        assertEquals(SealedMode.Locked to 0, form.sealedMode to rig.asked)
        form.enterFront()
        form.openAgain()
        assertEquals(SealedMode.Prefilled, form.sealedMode)
    }

    @Test
    fun aPromptAnsweredAfterTheScreenWasLeftFillsNothing() = runBlocking {
        val rig = rig()
        val form = rig.form()
        whileAsked(rig, form) { form.leaveScreen() }
        assertEquals(SealedMode.Locked, form.sealedMode)
        assertWiped(form)
    }

    /** The prompt itself may take the front from the app: the values land covered, and show once it is back. */
    @Test
    fun aPromptAnsweredWhileNotInFrontFillsCovered() = runBlocking {
        val rig = rig()
        val form = rig.form()
        whileAsked(rig, form) { form.leaveFront() }
        assertEquals(SealedMode.Prefilled, form.sealedMode)
        assertTrue(form.covered)
        form.enterFront()
        assertFalse(form.covered)
    }

    @Test
    fun aPromptAnsweredAfterTheFormClosedFillsNothing() = runBlocking {
        val rig = rig()
        val form = rig.form()
        whileAsked(rig, form) { form.close() }
        assertEquals(SealedMode.Plain, form.sealedMode)
        assertWiped(form)
    }

    /** The form changed while the prompt was up. */
    @Test
    fun aPromptAnsweredAfterTheFormChangedFillsNothing() = runBlocking {
        val rig = rig()
        val form = rig.form()
        whileAsked(rig, form) {
            rig.fake.addFormField("school", "edit", formField("target", SetupFieldType.Text))
            form.load()
        }
        assertEquals(SealedMode.Fallback(PrefillFallback.Fail), form.sealedMode)
        assertWiped(form)
    }

    @Test
    fun everyDismissalWipes() = runBlocking {
        val rig = rig()
        val tab = ModuleTabModel("school", "Diary", rig.app.hub, "en").also { it.load() }
        suspend fun open(): ModuleFormModel {
            val row = tab.screen!!.sections.flatMap { it.rows }.first { it.section == "logins" && it.id == "k1" }
            tab.choose(row.actions.first { it.id == "edit" }, row)
            return tab.openForm!!.also {
                it.load()
                assertEquals(SealedMode.Prefilled, it.sealedMode)
            }
        }
        open().let {
            tab.closeForm()
            assertWiped(it)
        }
        open().let {
            tab.close()
            assertWiped(it)
        }
        open().let {
            it.type("alias", "work")
            tab.finish(it, it.submit())
            assertNull(tab.openForm)
            assertWiped(it)
        }
    }

    // The address

    @Test
    fun changingTheAddressSaysTheLoginGoesWithIt() = runBlocking {
        val form = rig().opened()
        assertFalse(form.urlChanged(form.field("site")))
        form.type("site", "https://login.example.net")
        assertTrue(form.urlChanged(form.field("site")))
        assertFalse(form.urlChanged(form.field("alias")))
    }

    // A key two fields share

    /** A text field under the password's key, after it or before it: nothing is drawn, opened or sent. */
    @Test
    fun aFormThatSharesTheSealedKeyIsNeverFilledAndNeverPostsIt() = runBlocking {
        for (after in listOf(true, false)) {
            val rig = rig()
            val plain = formField("password", SetupFieldType.Text, "new-password")
            rig.api.rewrite = { it.copy(fields = if (after) it.fields + plain else listOf(plain) + it.fields) }
            val form = rig.loaded()
            assertFalse("Update the app", form.isDrawable)
            assertEquals(SealedMode.Plain to 0, form.sealedMode to rig.asked)
            form.type("alias", "work")
            form.type("password", "typed")
            assertFalse(form.canSubmit)
            assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
            assertTrue(rig.fake.receivedForms().isEmpty())
            // Even so, the payload never names a key that a field sealed to the device uses.
            val payload = ModuleFormModel.payload(
                form.fields, mapOf("site" to "https://a.example", "password" to "p"), null, "school", "edit", rig.app.hub.me,
            )
            assertTrue("password" !in payload && payload["site"] == "https://a.example")
        }
    }

    // All or none in an edit form

    @Test
    fun aPlainEditFormSendsItsSealedFieldsAllOrNone() = runBlocking {
        val form = rig(FakeHub.PrefillOffer.NONE).loaded()
        assertTrue(form.sealedMode == SealedMode.Plain && form.isEdit)
        form.type("alias", "work")
        assertTrue("all empty: nothing sealed is sent", form.canSubmit)
        form.type("password", "only the password")
        assertFalse("a partial bundle would replace the stored login whole", form.canSubmit)
        assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("login")))
        form.type("login", "alice@example.com")
        assertTrue(form.canSubmit)
    }

    /** The same for a row whose form has no text to prefill, and no bundle: a value may be stored all the same. */
    @Test
    fun aRowsFormWithNothingPrefilledSendsThemAllOrNone() = runBlocking {
        val rig = rig(FakeHub.PrefillOffer.NONE)
        rig.api.rewrite = { it.copy(fields = it.fields.filter(FormField::sealsToDevice)) }
        val form = rig.loaded()
        assertFalse("not told from a new entry", form.isEdit)
        form.type("password", "only the password")
        assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("login")))
        assertFalse("the stored login would be dropped", form.canSubmit)
        form.type("login", "alice@example.com")
        assertTrue(form.canSubmit)
    }

    @Test
    fun aPrefilledFormNeverDropsAStoredValueAndKeepsOneItNeverHeld() = runBlocking {
        val form = rig().opened()
        form.type("login", "")
        assertFalse("the login the person saw, emptied, would be dropped", form.canSubmit)
        assertEquals(SealedPrompt.Required, form.sealedPrompt(form.field("login")))
        form.type("login", "alice@example.org")
        assertTrue(form.canSubmit)

        // A login saved with a password only stays editable as it is.
        val passwordOnly = rig(secrets = mapOf("password" to "only a password")).opened()
        passwordOnly.type("alias", "work")
        assertTrue(passwordOnly.canSubmit)
    }

    @Test
    fun aWeakenedLaterReadWipesTheOpenedValues() = runBlocking {
        val rig = rig()
        val form = rig.opened()
        rig.fake.addFormField("school", "edit", formField("password", SetupFieldType.Secret))
        form.load()
        assertEquals(listOf("password"), form.weakened)
        assertFalse(form.isDrawn || form.canOpenAgain)
        assertWiped(form)
    }
}
