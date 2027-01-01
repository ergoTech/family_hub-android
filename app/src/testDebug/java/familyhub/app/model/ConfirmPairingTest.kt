package familyhub.app.model

import familyhub.app.model.ConfirmSheetModel.Outcome
import familyhub.app.model.ConfirmSheetModel.Phase
import familyhub.app.model.ConfirmSheetModel.TrustWarning
import familyhub.fakehub.FakeConfirmKind
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.ConfirmItem
import familyhub.hubkit.confirm.ReceiverCode
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.TrustCheck
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushPublicApi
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration

/**
 * Pairing a receiver (`fh:docs/CONTRACT.md`, "Pairing a receiver" and "A confirmation in place"): the cases of
 * `fh:ios/FamilyHubTests/Confirm/PairingTests.swift` (family-hub v1.23.0), and an answer that names its confirmation.
 */
class ConfirmPairingTest {
    /** The hub with a school diary that offers «Pair a Mac»: its form, and the pairing that a sent form starts. */
    private class Diary(private val fake: FakeHub) : HubApi by fake {
        /** The form's prefill, and whether its field says `pins: receiver`. */
        var prefill: String? = null
        var pins = true

        /** The same for the reads after the first refused POST; null: [pins] goes on. */
        var pinsAfterRefusal: Boolean? = null

        /** What the next POSTs fail with, one each. */
        val refusals = ArrayDeque<HubError>()

        /** The key the module has the phone pin. */
        var identity = FakeHub.PAIRING_IDENTITY

        /** What a taken form answers: the confirmation is named in place. */
        var names = false
        val posts = mutableListOf<FormRequest>()

        /** Changes the document of a confirmation on its way to the phone. */
        var change: (ConfirmDocument) -> ConfirmDocument = { it }

        override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest) = ModuleForm(
            id = formId, title = words("Pair a Mac"),
            fields = listOf(
                FormField(
                    "code", words("Code from the computer"), SetupFieldType.Text, required = true, value = prefill, scan = "qr",
                    pins = if (pins) "receiver" else null,
                ),
            ),
        )

        override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult {
            posts += request
            refusals.removeFirstOrNull()?.let {
                pins = pinsAfterRefusal ?: pins
                throw it
            }
            if (request.values["code"].orEmpty().startsWith("AAAA")) {
                throw HubError(HubErrorCode.FormRefused, 422)
            }
            val id = fake.askPairing(identity)
            return TabActionResult(toast = "Confirm on your phone.", confirm = id.takeIf { names })
        }

        override suspend fun confirmDocument(id: String, device: String) = change(fake.confirmDocument(id, device))

        private fun words(en: String) = LocalizedText(mapOf("en" to en))
    }

    private lateinit var diary: Diary
    /** The reads of a confirmation by its capability alone. */
    private var publicReads = 0
    private val app = ConfirmPhone(
        client = { fake -> Diary(fake).also { diary = it } },
        public = { fake ->
            object : PushPublicApi by fake {
                override suspend fun confirmation(ref: PushConfirmRef) = fake.confirmation(ref).also { publicReads++ }
            }
        },
    )

    @After
    fun close() = app.close()

    private suspend fun form() =
        ModuleFormModel("school", "pair", TabActionRequest.document("pair"), "Pair a Mac", app.hub, "en").also { it.load() }

    private suspend fun pair(code: String): ModuleFormModel.Outcome = form().let {
        it.type("code", code)
        it.submit()
    }

    private fun kept() = app.phone.codes.codes(app.origin, "school", app.clock)
    private fun pinned() = app.pins.pins(app.origin)
    private val typed = ReceiverCode.grouped(FakeHub.PAIRING_CODE).lowercase()

    @Test
    fun theCodeSentWithTheFormMakesThePairingAOneTapApproval() = runBlocking {
        val outcome = pair(typed)
        assertEquals("Confirm on your phone.", (outcome as ModuleFormModel.Outcome.Done).result.toast)
        assertEquals(listOf(FakeHub.PAIRING_CODE), kept())
        assertEquals("the list was read again", "Pair macbook-pro?", app.confirms.items.first().title)

        val sheet = app.tap()
        assertEquals("macbook-pro", sheet.checked!!.trust!!.name)
        assertEquals(TrustCheck.Matches(FakeHub.PAIRING_CODE), sheet.trustCheck)
        assertTrue(sheet.canApprove && sheet.isApprovable && !sheet.codeOnSheet)
        assertNull("a first receiver: no warning", sheet.trustWarning)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Paired("macbook-pro")), sheet.phase)
        assertEquals("one prompt, no trust step", 1, app.prompts.size)
        val result = app.result(sheet)
        assertTrue(result.state == "approved" && result.signed && result.envelope == null)
        val pin = pinned().single()
        assertTrue(pin.name == "macbook-pro" && pin.module == "school" && pin.receiver.startsWith("rcv_pair_"))
        assertEquals("the code is used up", emptyList<String>(), kept())
    }

    @Test
    fun aCodeTheModuleRefusesIsNotKept() = runBlocking {
        assertEquals(ModuleFormModel.Outcome.Stays, pair("AAAA BBBB CCCC DDDD"))
        assertEquals(emptyList<String>(), kept())
    }

    @Test
    fun aKeyThatIsNotTheEnteredCodeCanOnlyBeDenied() = runBlocking {
        app.phone.codes.keep("AAAA BBBB CCCC DDDD", app.origin, "school", app.clock)
        assertNotNull(app.fake.askPairing())
        val sheet = app.tap()
        assertEquals(TrustCheck.Mismatch(ReceiverCode.grouped(FakeHub.PAIRING_CODE)), sheet.trustCheck)
        assertFalse(sheet.isApprovable)
        assertFalse("no code on the sheet: only Deny", sheet.codeOnSheet)
        // Even the right code entered on the sheet does not help: what was kept decides.
        sheet.enteredCode = FakeHub.PAIRING_CODE
        assertFalse(sheet.isApprovable)
        sheet.approve()
        assertEquals(Phase.Ready, sheet.phase)
        assertEquals("no prompt, nothing sent", 0, app.prompts.size)
        assertEquals("open", app.result(sheet).state)
        sheet.deny()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        assertEquals(emptyList<ReceiverPin>(), pinned())
        assertEquals("a denial keeps what was entered", 1, kept().size)
    }

    @Test
    fun withNothingKeptApproveWaitsForAMatchingCodeOnTheSheet() = runBlocking {
        app.fake.askPairing()
        val sheet = app.tap()
        assertTrue(sheet.codeOnSheet && sheet.trustCheck == TrustCheck.NeedsCode && !sheet.isApprovable)
        sheet.approve()
        assertEquals("no prompt without a code", 0, app.prompts.size)

        // A part of a code says nothing yet; a whole other code is wrong; the right one, typed any way, matches.
        sheet.enteredCode = "aaaa bbbb"
        assertTrue(!sheet.isApprovable && !sheet.isWrongEntry)
        sheet.enteredCode = "AAAA-BBBB-CCCC-DDDD"
        assertTrue(!sheet.isApprovable && sheet.isWrongEntry)
        sheet.approve()
        assertTrue(sheet.phase == Phase.Ready && app.prompts.isEmpty())
        sheet.enteredCode = typed
        assertEquals(TrustCheck.Matches(FakeHub.PAIRING_CODE), sheet.trustCheck)
        assertTrue(sheet.isApprovable && !sheet.isWrongEntry)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Paired("macbook-pro")), sheet.phase)
        assertEquals(1, app.prompts.size)
        assertEquals(1, pinned().size)
    }

    @Test
    fun aPendingPairingOpensFromTheBanner() = runBlocking {
        app.fake.askPairing()
        app.confirms.refresh()
        app.confirms.open(app.confirms.items.single())
        val sheet = app.confirms.sheet!!
        assertTrue(sheet.checked!!.trust != null && sheet.canApprove && !sheet.isApprovable)
        sheet.enteredCode = FakeHub.PAIRING_CODE
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Paired("macbook-pro")), sheet.phase)
        app.confirms.refresh()
        assertEquals(0, app.confirms.items.size)
    }

    // A hub or a module that lies

    @Test
    fun aPinsFieldStartsEmptyAndItsPrefillIsNeverKept() = runBlocking {
        diary.prefill = FakeHub.STRANGER_CODE
        diary.identity = FakeHub.STRANGER_IDENTITY
        val form = form()
        assertEquals("the field starts empty", "", form.values["code"])
        assertFalse(form.canSubmit)
        // The person scans the real Mac; the lying module pairs the stranger: the kept code tells them apart.
        form.type("code", FakeHub.PAIRING_CODE)
        form.submit()
        assertEquals(listOf(FakeHub.PAIRING_CODE), kept())
        val sheet = app.tap()
        assertEquals(TrustCheck.Mismatch(ReceiverCode.grouped(FakeHub.STRANGER_CODE)), sheet.trustCheck)
        assertTrue(!sheet.isApprovable && !sheet.codeOnSheet)
    }

    @Test
    fun aFormWithoutPinsKeepsNothingAndThePairingNeedsTheRealCodeOnTheSheet() = runBlocking {
        diary.prefill = FakeHub.STRANGER_CODE
        diary.pins = false
        diary.identity = FakeHub.STRANGER_IDENTITY
        val form = form()
        assertFalse(form.pinsDropped)
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        assertEquals("no pins field: nothing kept", emptyList<String>(), kept())
        val sheet = app.tap()
        assertTrue(sheet.codeOnSheet && !sheet.isApprovable)
        sheet.enteredCode = FakeHub.PAIRING_CODE
        assertTrue("the real Mac's code is not the stranger's", sheet.isWrongEntry && !sheet.isApprovable)
        sheet.approve()
        assertTrue(sheet.phase == Phase.Ready && app.prompts.isEmpty() && pinned().isEmpty())
    }

    @Test
    fun aFormOnceReadWithPinsThatComesBackWithoutIsRefused() = runBlocking {
        assertFalse(form().pinsDropped)
        diary.pins = false
        val form = form()
        assertTrue(form.pinsDropped)
        form.type("code", FakeHub.PAIRING_CODE)
        assertFalse(form.canSubmit)
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals("nothing reached the hub", 0, diary.posts.size)
        assertEquals(emptyList<String>(), kept())

        // Signing out of the hub forgets what was remembered.
        app.phone.forget(app.origin, tellHub = false)
        assertFalse(form().pinsDropped)
    }

    /** The module's key changed: the form is read again and sent once more. */
    private val keyExpired = HubError(
        HubErrorCode.FormRefused, 422, "The form expired. Send it again.",
        details = JsonObject(mapOf("code" to JsonPrimitive("key_expired"))),
    )

    /** The hub's own text stood in a plain field, and the field became `pins: receiver` in a later read. */
    private suspend fun assertTheHubsTextIsNeverTheEnteredCode(refusal: HubError) {
        diary.prefill = FakeHub.STRANGER_CODE
        diary.identity = FakeHub.STRANGER_IDENTITY
        diary.pins = false
        diary.pinsAfterRefusal = true
        diary.refusals += refusal
        val form = form()
        assertEquals("a plain field shows its prefill", FakeHub.STRANGER_CODE, form.values["code"])
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals("nothing is sent again by itself", 1, diary.posts.size)
        assertTrue(form.form!!.pinsField != null && !form.pinsDropped)
        assertEquals("the field that became a code's starts empty", "", form.values["code"])
        assertNotNull("the person is told that nothing was taken", form.problem)
        assertFalse(form.canSubmit)
        // The camera goes back to what the form brought: not the hub's text either.
        form.resumeScan()
        assertEquals("", form.values["code"])
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals(1, diary.posts.size)
        assertEquals(emptyList<String>(), kept())

        // The person scans the real Mac, and the stranger's key does not pass for it.
        form.type("code", FakeHub.PAIRING_CODE)
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        assertEquals(listOf(FakeHub.PAIRING_CODE), kept())
        val sheet = app.tap()
        assertEquals(TrustCheck.Mismatch(ReceiverCode.grouped(FakeHub.STRANGER_CODE)), sheet.trustCheck)
        assertFalse(sheet.isApprovable)
    }

    @Test
    fun aFieldThatBecomesPinsWhenTheKeyExpiredStartsEmptyAndNothingIsSentAgain() = runBlocking {
        assertTheHubsTextIsNeverTheEnteredCode(keyExpired)
    }

    @Test
    fun aFieldThatBecomesPinsAfterARequestTheHubCallsWrongStartsEmpty() = runBlocking {
        assertTheHubsTextIsNeverTheEnteredCode(HubError(HubErrorCode.Invalid, 400, "for the logs only"))
    }

    @Test
    fun aCodeEnteredInAPinsFieldIsSentAgainForANewKeyAndKept() = runBlocking {
        diary.refusals += keyExpired
        assertTrue(pair(typed) is ModuleFormModel.Outcome.Done)
        assertEquals(2, diary.posts.size)
        assertEquals(listOf(FakeHub.PAIRING_CODE), kept())
    }

    @Test
    fun aCodeEnteredInAPinsFieldStaysWhenTheFormIsReadAgain() = runBlocking {
        diary.refusals += HubError(HubErrorCode.Invalid, 400, "for the logs only")
        val form = form()
        form.type("code", typed)
        assertEquals(ModuleFormModel.Outcome.Stays, form.submit())
        assertEquals("what the person entered is not asked for twice", typed, form.values["code"])
        assertTrue(form.submit() is ModuleFormModel.Outcome.Done)
        assertEquals(listOf(FakeHub.PAIRING_CODE), kept())
    }

    // The trust step's protections on the pairing's sheet

    @Test
    fun aPairingListsTheTrustedReceiversAndWarnsLoudlyOnTheSameName() = runBlocking {
        val twin = app.pin("rcv_mac_0", "macbook-pro")
        app.pin("rcv_o", "Elsewhere", module = "other")
        app.phone.codes.keep(FakeHub.PAIRING_CODE, app.origin, "school", app.clock)
        // The vault names a taken name `-2`: still the same name to a person.
        app.fake.askPairing(name = "macbook-pro-2")
        val sheet = app.tap()
        assertEquals("this module's receivers only", listOf(twin), sheet.trusted)
        assertEquals(TrustWarning.SameName(twin), sheet.trustWarning)
        assertTrue("a warning, not a block: the person decides", sheet.isApprovable)
        sheet.deny()
        assertEquals(Phase.Done(Outcome.Denied), sheet.phase)
        assertEquals(2, pinned().size)
    }

    @Test
    fun aSecondReceiverOfTheModuleIsWarnedAbout() = runBlocking {
        app.pin("rcv_b", "Bella's Mac")
        app.phone.codes.keep(FakeHub.PAIRING_CODE, app.origin, "school", app.clock)
        app.fake.askPairing()
        val sheet = app.tap()
        assertEquals(TrustWarning.Another, sheet.trustWarning)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Paired("macbook-pro")), sheet.phase)
    }

    // An answer that names its confirmation (R1–R4, R7)

    @Test
    fun anAnswerThatNamesItsConfirmationOpensItsSheet() = runBlocking {
        diary.names = true
        val done = pair(typed) as ModuleFormModel.Outcome.Done
        assertTrue(app.confirms.openAnswered(done.result.confirm!!, done.context))
        val sheet = app.confirms.sheet!!
        assertEquals(done.result.confirm, sheet.id)
        assertTrue("the code sent with the form is its key's", sheet.isApprovable)
        assertEquals("the document that passed the rules is the one shown", 0, publicReads)
        sheet.approve()
        assertEquals(Phase.Done(Outcome.Paired("macbook-pro")), sheet.phase)
    }

    private fun ConfirmDocument.with(item: ConfirmItem? = this.item, cap: String? = this.cap) =
        ConfirmDocument(state, hub, id, module, moduleName, item, cap)

    @Test
    fun anAnswerThatNamesAnotherConfirmationOpensNothing() = runBlocking {
        val before = app.fake.askConfirm(FakeConfirmKind.PLAIN)!!
        app.confirms.refresh()
        val context = app.confirms.answerContext("school")
        assertFalse("it was open before the tap (R4)", app.confirms.openAnswered(before, context))

        val named = app.fake.askConfirm(FakeConfirmKind.PLAIN)!!
        assertFalse("another module's (R1)", app.confirms.openAnswered(named, app.confirms.answerContext("notes")))
        for ((rule, change) in listOf<Pair<String, (ConfirmDocument) -> ConfirmDocument>>(
            "another person's (R2)" to { it.with(item = it.item!!.copy(person = "per_other")) },
            "another account's (R2)" to { it.with(item = it.item!!.copy(account = "acc_other")) },
            "without this phone's capability (R3)" to { it.with(cap = null) },
            "settled (R3)" to { ConfirmDocument("denied") },
            "of another hub" to { ConfirmDocument(it.state, "https://other.example.org", it.id, it.module, it.moduleName, it.item, it.cap) },
        )) {
            diary.change = change
            assertFalse(rule, app.confirms.openAnswered(named, context))
        }
        diary.change = { it }
        app.clock = app.clock + Duration.ofSeconds(61)
        assertFalse("older than the tap (R4)", app.confirms.openAnswered(named, app.confirms.answerContext("school")))
        assertFalse("no such one", app.confirms.openAnswered("ntf_none", context))
        assertNull(app.confirms.sheet)
        assertTrue("and as it is, it opens", app.confirms.openAnswered(named, context))
    }

    @Test
    fun anAnswerNeverTakesThePlaceOfARequestBeingDecided() = runBlocking {
        val sheet = app.ask(FakeConfirmKind.PLAIN)
        val context = app.confirms.answerContext("school")
        val named = app.fake.askConfirm(FakeConfirmKind.PLAIN)!!
        assertFalse(app.confirms.openAnswered(named, context))
        assertEquals(sheet, app.confirms.sheet)
    }
}
