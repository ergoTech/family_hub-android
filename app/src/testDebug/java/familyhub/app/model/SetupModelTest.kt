package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.fakehub.SetupCodeLinking
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.AccountRef
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.MePerson
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SealKey
import familyhub.hubkit.models.SetupCode
import familyhub.hubkit.models.SetupField
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SetupStep
import familyhub.hubkit.sealed.SealError
import familyhub.hubkit.sealed.SealException
import familyhub.hubkit.sealed.freshKey
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * C3: the module's own setup form, as the web's `SetupSheet` builds it, on FakeHub's family setup (the school diary) and
 * its stepped personal one with a sealed field (the notebook). The cases of `SetupFormTests`
 * (`fh:ios/FamilyHubTests/Services/SetupFormTests.swift`, family-hub v1.11.0), and the ones of the brief that the iPhone
 * app's tests leave to its UI: a key that changed, a key the app must not seal to, an address without its scheme.
 */
class SetupModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private class Made(val app: FamilyApp, val form: SetupModel, val answers: MutableList<SetupState>)

    private fun make(
        scenario: Scenario,
        module: String,
        now: () -> Long = { 0L },
        client: (FakeHub) -> HubApi = { it },
    ): Made = runBlocking {
        val made = FamilyApp.make(scenario, stepUpFresh = true, client = client).also { app = it }
        val services = ServicesModel(made.hub, quoting = { text, _ -> "“$text”" })
        services.load()
        val answers = mutableListOf<SetupState>()
        val form = SetupModel(services.card(module)!!, made.hub, changed = { answers += it }, quoting = { text, _ -> "“$text”" }, now = now)
        form.load()
        Made(made, form, answers)
    }

    private fun SetupModel.fill(vararg typed: Pair<String, String>) {
        values = typed.toMap()
    }

    // The family's setup

    @Test
    fun aFamilySetupShowsAllItsFieldsAtOnce() {
        val form = make(Scenario.Trouble, "school").form
        assertNull(form.at)
        assertEquals(listOf("login", "password"), form.fields.map { it.key })
        assertEquals(listOf(SetupFieldType.Text, SetupFieldType.Secret), form.fields.map { it.type })
        assertEquals("Diary login", SetupModel.label(form.fields[0], "en"))
        assertEquals("Логін щоденника", SetupModel.label(form.fields[0], "uk"))
        assertEquals("Diary login", SetupModel.label(form.fields[0], "de"))
        // The module's error, without words of its own in the manifest: the hub's words for the code.
        assertEquals(form.hub.text(R.string.setup_error_invalid_credentials), form.problem)
        assertFalse(form.offersReset)
    }

    @Test
    fun requiredFieldsMustBeFilled() = runBlocking {
        val form = make(Scenario.Trouble, "school").form
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertEquals(setOf("login", "password"), form.missing)
        form.fill("login" to "carlos")
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertEquals(setOf("password"), form.missing)
    }

    @Test
    fun savingSendsTheFieldsAndTheServiceAccepts() = runBlocking {
        val made = make(Scenario.Trouble, "school")
        made.form.fill("login" to "carlos", "password" to "secret-1")
        assertEquals(SetupModel.Outcome.Saved, made.form.submit())
        assertTrue(made.form.values.isEmpty())
        assertTrue(made.app.fake.setup("school").configured)
        assertEquals(1, made.answers.size)
    }

    @Test
    fun aRefusedLoginStaysWithTheModulesProblem() = runBlocking {
        val form = make(Scenario.Trouble, "school").form
        form.fill("login" to "carlos", "password" to "wrong")
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertEquals("invalid_credentials", form.state?.error)
        assertNotNull(form.problem)
    }

    @Test
    fun nothingTypedOnAKeptSetupClosesWithoutSending() = runBlocking {
        val made = make(Scenario.Default, "school")
        assertTrue(made.form.fields.all { it.set })
        assertEquals(SetupModel.Outcome.NothingToSend, made.form.submit())
        assertTrue(made.answers.isEmpty())
    }

    @Test
    fun aCancelledStepUpKeepsWhatWasTyped() = runBlocking {
        val made = make(Scenario.Trouble, "school")
        made.app.fake.expireStepUp()
        made.app.env.verifier.failure = PasskeyError.CANCELLED
        made.form.fill("login" to "carlos", "password" to "secret-1")
        assertEquals(SetupModel.Outcome.Stays, made.form.submit())
        assertEquals(mapOf("login" to "carlos", "password" to "secret-1"), made.form.values)
        assertNull(made.form.error)
        assertFalse(made.form.saving)
    }

    @Test
    fun resetClearsTheFamilysSetup() = runBlocking {
        val made = make(Scenario.Default, "school")
        assertTrue(made.form.offersReset)
        assertTrue(made.form.clear(SetupModel.Clearing.Reset))
        assertEquals(false, made.form.state?.configured)
        assertTrue(made.app.fake.setup("school").fields.all { !it.set })
        assertEquals(ServicesModel.Flash.SetupReset("“Diary”"), made.form.clearedWords(SetupModel.Clearing.Reset))
    }

    // A stepped personal setup with a sealed field

    @Test
    fun aSteppedSetupGoesStepByStepAndSealsOnThePhone() = runBlocking {
        val made = make(Scenario.Personal, "notes")
        val form = made.form
        assertEquals(0, form.at?.index)
        assertEquals(2, form.at?.total)
        assertEquals(listOf("login"), form.fields.map { it.key })
        assertNotNull(form.note)
        form.fill("login" to "alice@example.com")
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        // The next step is a fresh form.
        assertEquals(1, form.at?.index)
        assertEquals(listOf("code", "password"), form.fields.map { it.key })
        assertEquals(SetupFieldType.Sealed, form.fields.last().type)
        assertTrue(form.values.isEmpty())
        assertTrue(form.offersStartOver)
        form.fill("code" to "123456", "password" to "notebook password")
        assertEquals(SetupModel.Outcome.Saved, form.submit())
        assertNull(form.values["password"])
        // FakeHub takes a sealed field only in its sealed form: it was sealed on the phone.
        assertTrue(made.app.fake.setup("notes").configured)
    }

    @Test
    fun aModulesErrorUsesTheManifestsWords() = runBlocking {
        val form = make(Scenario.Personal, "notes").form
        form.fill("login" to "alice@example.com")
        form.submit()
        form.fill("code" to "000000")
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertEquals("invalid_code", form.state?.error)
        assertEquals("That code didn't work. Check the email and enter it again.", form.problem)
    }

    @Test
    fun aSealedValueLeavesTheFormEvenWhenTheStepUpIsCancelled() = runBlocking {
        val made = make(Scenario.Personal, "notes")
        made.form.fill("login" to "alice@example.com")
        made.form.submit()
        made.app.fake.expireStepUp()
        made.app.env.verifier.failure = PasskeyError.CANCELLED
        made.form.fill("code" to "123456", "password" to "notebook password")
        assertEquals(SetupModel.Outcome.Stays, made.form.submit())
        assertEquals(mapOf("code" to "123456"), made.form.values)
    }

    @Test
    fun aSealedValueTooLongIsRefusedBeforeAnythingIsSent() = runBlocking {
        val made = make(Scenario.Personal, "notes")
        made.form.fill("login" to "alice@example.com")
        made.form.submit()
        made.form.fill("code" to "123456", "password" to "ж".repeat(200))
        assertEquals(SetupModel.Outcome.Stays, made.form.submit())
        assertEquals(setOf("password"), made.form.tooLong)
        assertNotNull(made.form.values["password"])
        assertEquals(1, made.answers.size)
    }

    @Test
    fun startOverGoesBackToTheFirstStep() = runBlocking {
        val form = make(Scenario.Personal, "notes").form
        form.fill("login" to "alice@example.com")
        form.submit()
        assertEquals(1, form.at?.index)
        assertTrue(form.clear(SetupModel.Clearing.StartOver))
        assertEquals(0, form.at?.index)
        assertNull(form.clearedWords(SetupModel.Clearing.StartOver))
    }

    @Test
    fun aFinishedSteppedSetupShowsNoFormOnlyTheSignOut() = runBlocking {
        val made = make(Scenario.PersonalMember, "notes")
        assertTrue(made.form.isFinishedSteps)
        assertTrue(made.form.offersReset)
        assertTrue(made.form.clear(SetupModel.Clearing.SignOut))
        assertFalse(made.app.fake.setup("notes").configured)
        assertEquals(ServicesModel.Flash.SignedOut("“Notebook”"), made.form.clearedWords(SetupModel.Clearing.SignOut))
    }

    // The payload

    @Test
    fun thePayloadSealsSealedFieldsAndSkipsEmptyOnes() = runBlocking {
        val key = sealingKey(make(Scenario.Personal, "notes"))
        val me = Me(person = MePerson("per_alice", "Alice", Role.Owner, superadmin = false), account = AccountRef("acc_family", "Rivera"))
        val fields = listOf(
            SetupField("code", LocalizedText.plain("Code"), SetupFieldType.Text, required = true, set = false),
            SetupField("password", LocalizedText.plain("Password"), SetupFieldType.Sealed, required = false, set = false),
            SetupField("note", LocalizedText.plain("Note"), SetupFieldType.Text, required = false, set = false),
        )
        val payload = SetupModel.payload(fields, mapOf("code" to "123456", "password" to "s3cret", "note" to "  "), key, "notes", me)
        assertEquals(listOf("code", "password"), payload.keys.sorted())
        assertEquals("123456", payload["code"])
        val sealed = payload.getValue("password")
        assertTrue(sealed.startsWith("sealed.v1.test-only-key-1."))
        assertFalse(sealed.contains("s3cret"))
        // No key, or no person to seal for: nothing at all.
        for ((k, who) in listOf(null to me, key to null)) {
            try {
                SetupModel.payload(fields, mapOf("password" to "s3cret"), k, "notes", who)
                fail("sealed without a key or a person")
            } catch (e: SealException) {
                assertEquals(SealError.KEY, e.error)
            }
        }
    }

    @Test
    fun theStepIsTheOneTheModuleNames() {
        val steps = listOf(SetupStep("login"), SetupStep("code"))
        assertNull(SetupStepAt.of(emptyList(), "login"))
        assertEquals(0, SetupStepAt.of(steps, null)?.index)
        assertEquals(1, SetupStepAt.of(steps, "code")?.index)
        assertEquals(true, SetupStepAt.of(steps, "code")?.isLast)
        assertEquals(0, SetupStepAt.of(steps, "gone")?.index)
    }

    // Setup codes (family-hub v1.24.0): the linked-device sample of FakeHub

    private fun linked(linking: SetupCodeLinking = SetupCodeLinking.Manual): Made =
        make(Scenario.Default, "linked") { fake -> fake.also { it.offerSetupCode(linking) } }

    /** Past the phone step: at the waiting step, the pairing code shown. */
    private fun Made.atTheCode() = runBlocking {
        form.fill("phone" to "+48 600 000 000")
        assertEquals(SetupModel.Outcome.Stays, form.submit())
    }

    @Test
    fun aWaitingStepShowsTheModulesCodeAndCheckOnlyReads() = runBlocking {
        val made = linked()
        val form = made.form
        assertEquals(listOf("phone"), form.fields.map { it.key })
        assertFalse(form.isWaiting)
        made.atTheCode()
        assertEquals(1, form.at?.index)
        val code = form.fields.single()
        assertEquals(SetupFieldType.Code, code.type)
        assertTrue(form.isDrawable && form.isWaiting)
        assertEquals("K7QM-2X9P", form.code(code))
        assertNotNull(form.note)
        // Nothing is linked yet: a re-read and «Check» both find the same step.
        assertFalse(form.poll())
        assertFalse(form.check())
        assertTrue(form.isWaiting)
        // The other device takes the code: «Check» reads that at once, and the page has the done card.
        made.app.fake.linkSetupCode()
        assertTrue(form.check())
        assertTrue(form.isFinishedSteps)
        assertFalse(form.isWaiting)
        // Only the phone was written: «Check» is a read, and a code's key is never sent.
        assertEquals(listOf("linked:phone"), made.app.fake.receivedSetupPuts())
        assertTrue(made.answers.last().configured)
    }

    @Test
    fun aWaitingStepIsReadAgainUntilTheModuleIsDone() = runBlocking {
        val made = linked(SetupCodeLinking.AfterReads(2))
        made.atTheCode()
        val before = made.answers.size
        assertFalse(made.form.poll())
        // The same step again: the services are not told.
        assertEquals(before, made.answers.size)
        assertTrue(made.form.poll())
        assertTrue(made.form.isFinishedSteps)
        assertTrue(made.answers.last().configured)
        // Nothing waits any more: no read goes out.
        assertFalse(made.form.poll())
        assertEquals(listOf("linked:phone"), made.app.fake.receivedSetupPuts())
    }

    /** Setup reads share a per-minute budget: a `rate_limited` read or «Check» is waiting longer, never an error. */
    @Test
    fun tooManyReadsKeepTheStepWaitingAsLongAsTheHubSays() = runBlocking {
        var limited = false
        val made = make(Scenario.Default, "linked") { fake ->
            fake.offerSetupCode(SetupCodeLinking.Manual)
            object : HubApi by fake {
                var reads = 0

                override suspend fun setup(moduleId: String): SetupState {
                    if (limited) throw HubError(HubErrorCode.RateLimited, status = 429, retryAfter = if (reads++ == 0) 20 else null)
                    return fake.setup(moduleId)
                }
            }
        }
        made.atTheCode()
        assertEquals(SetupCode.WAIT_SECONDS, made.form.nextPollSeconds)
        limited = true
        assertFalse(made.form.poll())
        assertEquals(20, made.form.nextPollSeconds)
        // «Check» without a Retry-After never shortens the wait the hub asked for.
        assertFalse(made.form.check())
        assertNull("not an error", made.form.error)
        assertEquals(20, made.form.nextPollSeconds)
        assertTrue(made.form.isWaiting)
        // However long it lasts, too many reads never stop the page's own.
        repeat(SetupModel.MAX_POLL_FAILURES) { assertFalse(made.form.poll()) }
        assertFalse(made.form.refreshFailed)
        limited = false
        assertFalse(made.form.poll())
        assertEquals(SetupCode.WAIT_SECONDS, made.form.nextPollSeconds)
    }

    @Test
    fun startOverAndSignOutNeverSendACodesKey() = runBlocking {
        val made = linked()
        made.atTheCode()
        assertTrue(made.form.offersStartOver)
        assertTrue(made.form.clear(SetupModel.Clearing.StartOver))
        assertEquals(0, made.form.at?.index)
        made.atTheCode()
        made.app.fake.linkSetupCode()
        assertTrue(made.form.check())
        assertTrue(made.form.clear(SetupModel.Clearing.SignOut))
        assertEquals(false, made.form.state?.configured)
        assertEquals(listOf("linked:phone", "linked:phone", "linked:phone", "linked:phone"), made.app.fake.receivedSetupPuts())
    }

    /**
     * A waiting step's re-reads stop after [SetupModel.MAX_POLL_FAILURES] failed ones in a row (the module is off, the
     * hub answers 5xx): the page says it could not refresh and keeps the last code, and «Check» starts them again.
     */
    @Test
    fun failedReadsInARowStopThePagesOwnUntilCheck() = runBlocking {
        var failing = false
        val made = make(Scenario.Default, "linked") { fake ->
            fake.offerSetupCode(SetupCodeLinking.Manual)
            object : HubApi by fake {
                override suspend fun setup(moduleId: String): SetupState {
                    if (failing) throw HubError(HubErrorCode.Upstream, status = 502)
                    return fake.setup(moduleId)
                }
            }
        }
        made.atTheCode()
        val code = made.form.fields.single()
        failing = true
        repeat(SetupModel.MAX_POLL_FAILURES - 1) { assertFalse(made.form.poll()) }
        assertFalse(made.form.refreshFailed)
        // A good answer starts the count over.
        failing = false
        assertFalse(made.form.poll())
        failing = true
        repeat(SetupModel.MAX_POLL_FAILURES - 1) { assertFalse(made.form.poll()) }
        assertFalse(made.form.refreshFailed)
        assertFalse(made.form.poll())
        assertTrue(made.form.refreshFailed)
        assertNull("the page's own reads stay quiet", made.form.error)
        // The step did not change as far as the page knows: the code stays, and no read goes out by itself.
        assertEquals("K7QM-2X9P", made.form.code(code))
        assertTrue(made.form.isWaiting)
        failing = false
        made.app.fake.linkSetupCode()
        assertFalse(made.form.poll())
        assertTrue(made.form.isWaiting)
        // «Check» (or the retry) failing says why, and the page still does not read by itself.
        failing = true
        assertFalse(made.form.check())
        assertEquals(HubErrorCode.Upstream, (made.form.error as? HubError)?.code)
        made.form.error = null
        assertTrue(made.form.refreshFailed)
        failing = false
        assertTrue(made.form.check())
        assertFalse(made.form.refreshFailed)
        assertTrue(made.form.isFinishedSteps)
    }

    /** The waiting step reached again (after «Start over») waits afresh: the failures of the last visit are gone. */
    @Test
    fun aWaitingStepReachedAgainReadsAgain() = runBlocking {
        var failing = false
        val made = make(Scenario.Default, "linked") { fake ->
            fake.offerSetupCode(SetupCodeLinking.Manual)
            object : HubApi by fake {
                override suspend fun setup(moduleId: String): SetupState {
                    if (failing) throw HubError(HubErrorCode.Upstream, status = 502)
                    return fake.setup(moduleId)
                }
            }
        }
        made.atTheCode()
        failing = true
        repeat(SetupModel.MAX_POLL_FAILURES) { made.form.poll() }
        assertTrue(made.form.refreshFailed)
        failing = false
        assertTrue(made.form.clear(SetupModel.Clearing.StartOver))
        made.atTheCode()
        assertTrue(made.form.isWaiting)
        assertFalse(made.form.refreshFailed)
    }

    /** A `rate_limited` «Check» after the page stopped is waiting, not a dead retry: the re-reads start again. */
    @Test
    fun aRateLimitedRetryStartsTheReadsAgain() = runBlocking {
        var answer: HubError? = null
        val made = make(Scenario.Default, "linked") { fake ->
            fake.offerSetupCode(SetupCodeLinking.Manual)
            object : HubApi by fake {
                override suspend fun setup(moduleId: String): SetupState {
                    answer?.let { throw it }
                    return fake.setup(moduleId)
                }
            }
        }
        made.atTheCode()
        answer = HubError(HubErrorCode.Upstream, status = 502)
        repeat(SetupModel.MAX_POLL_FAILURES) { made.form.poll() }
        assertTrue(made.form.refreshFailed)
        answer = HubError(HubErrorCode.RateLimited, status = 429, retryAfter = 10)
        assertFalse(made.form.check())
        assertNull(made.form.error)
        assertFalse(made.form.refreshFailed)
        assertEquals(10, made.form.nextPollSeconds)
    }

    @Test
    fun aPageShownAgainReadsAtOnceButKeepsTheRateLimitWait() = runBlocking {
        var time = 1_000L
        var limited = false
        val made = make(Scenario.Default, "linked", now = { time }) { fake ->
            fake.offerSetupCode(SetupCodeLinking.Manual)
            object : HubApi by fake {
                override suspend fun setup(moduleId: String): SetupState {
                    if (limited) throw HubError(HubErrorCode.RateLimited, status = 429, retryAfter = 20)
                    return fake.setup(moduleId)
                }
            }
        }
        made.atTheCode()
        // Just read: a page that was never hidden waits out the usual time.
        time += 1_000
        assertEquals(2_000L, made.form.millisToNextRead)
        made.form.pageHidden()
        assertEquals(0L, made.form.millisToNextRead)
        // A read takes the hiding back.
        made.form.poll()
        assertEquals(SetupCode.WAIT_SECONDS * 1000L, made.form.millisToNextRead)
        // The hub's Retry-After holds through a hiding, and only what is left of it is waited.
        limited = true
        made.form.poll()
        made.form.pageHidden()
        time += 5_000
        assertEquals(15_000L, made.form.millisToNextRead)
        time += 15_000
        assertEquals(0L, made.form.millisToNextRead)
    }

    @Test
    fun aCodeIsNeitherRequiredNorSent() = runBlocking {
        val state = SetupState(
            fields = listOf(
                SetupField("phone", LocalizedText.plain("Phone"), SetupFieldType.Text, required = true, set = false, step = "a"),
                SetupField("pairing", LocalizedText.plain("Code"), SetupFieldType.Code, required = true, set = false, step = "a"),
            ),
            configured = false,
            step = "a",
            codes = mapOf("pairing" to "AB-12"),
        )
        assertEquals(mapOf("phone" to ""), SetupModel.blankValues(state))
        val payload = SetupModel.payload(state.fields, mapOf("phone" to "1", "pairing" to "AB-12"), null, "linked", null)
        assertEquals(mapOf("phone" to "1"), payload)
    }

    // What the brief adds

    /** The notebook's sealing key, as FakeHub's personal scenario publishes it on the step with the sealed field. */
    private fun sealingKey(made: Made): familyhub.hubkit.sealed.SealKey = runBlocking {
        made.app.fake.putSetup("notes", mapOf("login" to "alice@example.com"))
        made.app.fake.setup("notes").key!!.toSealKey()
    }

    /** A hub whose setup publishes [key] in place of its own: what a module that rotated its key does. */
    private class Rotating(private val hub: FakeHub, val key: SealKey) : HubApi by hub {
        var reads = 0

        override suspend fun setup(moduleId: String): SetupState {
            reads++
            return rotated(hub.setup(moduleId))
        }

        override suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState =
            rotated(hub.putSetup(moduleId, values))

        private fun rotated(state: SetupState) = if (state.key != null) state.copy(key = key) else state
    }

    private fun rotatedKey(kid: String, alg: String = "RSA-OAEP-256"): SealKey {
        val fresh = freshKey(3072, kid).sealKey
        return SealKey(kid, alg, fresh.spki)
    }

    @Test
    fun aKeyThatChangedRereadsTheFormAndNamesTheFieldsToTypeAgain() = runBlocking {
        lateinit var hub: Rotating
        val made = make(Scenario.Personal, "notes") { fake -> Rotating(fake, rotatedKey("rotated-key")).also { hub = it } }
        val form = made.form
        form.fill("login" to "alice@example.com")
        form.submit()
        form.fill("code" to "123456", "password" to "notebook password")
        val reads = hub.reads
        // The module does not know the key the form sealed to: it says so, and the form is read again at once.
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertEquals(SetupModel.Notice.KeyExpired, form.notice)
        assertEquals(reads + 1, hub.reads)
        assertEquals(form.hub.text(R.string.setup_error_key_expired, "“Password (if you set one)”"), form.problem)
        // What was sent is forgotten, the sealed value with it: the person types the fields named again.
        assertTrue(form.values.isEmpty())
    }

    @Test
    fun aKeyTheAppMustNotSealToSendsNothingAndRereadsTheForm() = runBlocking {
        lateinit var hub: Rotating
        val made = make(Scenario.Personal, "notes") { fake -> Rotating(fake, rotatedKey("wrong-alg", alg = "RSA-OAEP-512")).also { hub = it } }
        val form = made.form
        form.fill("login" to "alice@example.com")
        form.submit()
        form.fill("code" to "123456", "password" to "notebook password")
        val reads = hub.reads
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertEquals(SetupModel.Notice.BadKey, form.notice)
        assertEquals(form.hub.text(R.string.setup_sealed_bad_key), form.problem)
        assertEquals(reads + 1, hub.reads)
        // Nothing went out: the module still waits on the code.
        assertFalse(made.app.fake.setup("notes").configured)
        assertEquals(1, made.answers.size)
    }

    @Test
    fun aFieldOfANewerContractIsNotDrawnAndNothingIsSent() = runBlocking {
        class Newer(private val hub: FakeHub) : HubApi by hub {
            override suspend fun setup(moduleId: String): SetupState {
                val state = hub.setup(moduleId)
                return state.copy(fields = state.fields.map { if (it.key == "password") it.copy(type = SetupFieldType.fromWire("fingerprint")) else it })
            }
        }
        val made = make(Scenario.Trouble, "school") { Newer(it) }
        val form = made.form
        assertFalse(form.isDrawable)
        form.fill("login" to "carlos", "password" to "secret-1")
        assertEquals(SetupModel.Outcome.Stays, form.submit())
        assertFalse(made.app.fake.setup("school").configured)
        assertTrue(made.answers.isEmpty())
    }

    @Test
    fun twoFieldsWithOneKeyAreNotDrawnAndNothingIsSent() = runBlocking {
        // A hub that lies: the password field comes with the login's key, so a value could be sent under the other's.
        class Twin(private val hub: FakeHub) : HubApi by hub {
            override suspend fun setup(moduleId: String): SetupState {
                val state = hub.setup(moduleId)
                return state.copy(fields = state.fields.map { if (it.key == "password") it.copy(key = "login") else it })
            }
        }
        val made = make(Scenario.Trouble, "school") { Twin(it) }
        assertFalse(made.form.isDrawable)
        made.form.fill("login" to "carlos")
        assertEquals(SetupModel.Outcome.Stays, made.form.submit())
        assertTrue(made.answers.isEmpty())
    }

    @Test
    fun aKeyOutsideTheKeyFormIsNotDrawnEvenOnAnotherStep() = runBlocking {
        // The notebook's second step carries a key of the wrong form: the first step is not drawn either.
        class Odd(private val hub: FakeHub) : HubApi by hub {
            override suspend fun setup(moduleId: String): SetupState {
                val state = hub.setup(moduleId)
                return state.copy(fields = state.fields.map { if (it.key == "code") it.copy(key = "Code") else it })
            }
        }
        val made = make(Scenario.Personal, "notes") { Odd(it) }
        assertEquals(listOf("login"), made.form.fields.map { it.key })
        assertFalse(made.form.isDrawable)
    }

    @Test
    fun anAddressWithoutASchemeIsSentWithHttps() = runBlocking {
        class Spy(private val hub: FakeHub) : HubApi by hub {
            val sent = mutableListOf<Map<String, String>>()

            override suspend fun setup(moduleId: String): SetupState {
                val state = hub.setup(moduleId)
                return state.copy(fields = state.fields.map { if (it.key == "login") it.copy(autocomplete = "url") else it })
            }

            override suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState {
                sent += values
                return hub.putSetup(moduleId, values)
            }
        }
        lateinit var spy: Spy
        val form = make(Scenario.Trouble, "school") { Spy(it).also { s -> spy = s } }.form
        form.fill("login" to " ipko.pl ", "password" to "secret-1")
        assertEquals(SetupModel.Outcome.Saved, form.submit())
        assertEquals(listOf(mapOf("login" to "https://ipko.pl", "password" to "secret-1")), spy.sent)
    }
}
