package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.PersonRef
import familyhub.hubkit.models.RecoveryState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/**
 * The Admin store on a fake hub: reads, and every write with its step-up. The cases of `AdminStoreTests` of
 * `fh:ios/FamilyHubTests/Admin/AdminStoreTests.swift` (family-hub v1.11.0). The jobs here are read through the hub's
 * `job` route after the clock moved (`JobModel` is covered by `AdminFamiliesTest`).
 */
class AdminStoreTest {
    /** A clock a test moves by hand, so the fake hub's jobs finish when the test says. */
    private class TestClock {
        @Volatile var time: Instant = Instant.now()

        fun advance(seconds: Long) {
            time = time.plusSeconds(seconds)
        }
    }

    private val clock = TestClock()
    private val apps = mutableListOf<FamilyApp>()

    @After
    fun tearDown() = apps.forEach { it.close() }

    private fun app(
        scenario: Scenario = Scenario.Default,
        fresh: Boolean = true,
        client: (FakeHub) -> HubApi = { it },
    ) = FamilyApp.make(scenario, stepUpFresh = fresh, now = { clock.time }, client = client).also { apps += it }

    private fun storeOf(app: FamilyApp) = AdminStore(app.hub)

    private fun AdminStore.moduleOf(id: String): AdminModule = checkNotNull(module(id)) { "module $id" }

    private fun finishJobs() = clock.advance(60)

    private inline fun <reified E : Throwable> assertThrows(body: () -> Unit) {
        try {
            body()
        } catch (e: Throwable) {
            if (e is E) return
            throw e
        }
        fail("expected ${E::class.simpleName}")
    }

    // Reads

    @Test
    fun theRootReadsEverythingAtOnce() = runBlocking {
        val store = storeOf(app())
        store.refreshAll()
        assertEquals(listOf("school", "photos", "hello"), store.modules?.map { it.id })
        assertEquals(3, store.accounts?.size)
        assertEquals(listOf("weather"), store.kept.map { it.id })
        assertEquals(2, store.kept.first().keptIn)
        assertEquals(5, store.allowlist?.patterns?.size)
        assertEquals(true, store.alerts?.isEmpty())
    }

    @Test
    fun aFailedReadShowsItsErrorUntilItWorks() = runBlocking {
        var failing = true
        val app = app(client = { fake ->
            object : HubApi by fake {
                override suspend fun adminModules(): List<AdminModule> {
                    if (failing) throw HubError.unreachable()
                    return fake.adminModules()
                }
            }
        })
        val store = storeOf(app)
        store.refreshModules()
        assertTrue(store.modules == null && store.modulesError != null)
        failing = false
        store.refreshModules()
        assertTrue(store.modules != null && store.modulesError == null)
    }

    @Test
    fun alertsReachTheModuleRow() = runBlocking {
        val store = storeOf(app(Scenario.Trouble))
        store.refreshAll()
        assertEquals(listOf("acc_kowalscy"), store.alerts("school").accounts.map { it.account })
        assertEquals(ModuleState.Failed, store.moduleOf("hello").state)
        assertNull(store.telegram)
        store.refreshTelegram()
        assertTrue(store.telegram?.tokenSet == true && store.telegram?.watched == listOf("school"))
    }

    @Test
    fun aReleaseCheckIsReadOnceAndCanBeRefreshed() = runBlocking {
        val store = storeOf(app())
        store.refreshModules()
        store.loadRelease("school")
        assertEquals(
            UpdateLook.Update("v1.4.0", "v1.5.0", "https://github.com/example/school-module/releases/tag/v1.5.0"),
            UpdateLook.of(store.releases["school"]),
        )
        store.refreshRelease("photos", refresh = true)
        assertTrue("photos should be on the latest version", UpdateLook.of(store.releases["photos"]) is UpdateLook.Latest)
    }

    // Families

    @Test
    fun aNewFamilyComesWithItsOwnersInviteAndShowsInTheList() = runBlocking {
        val store = storeOf(app())
        store.refreshAccounts()
        val created = store.createFamily("Rivera", "Dana")
        assertEquals("Rivera", created.account.name)
        assertTrue(created.invite.url.startsWith("https://hub.example.org/join#t="))
        assertEquals(true, store.accounts?.any { it.name == "Rivera" })
    }

    @Test
    fun creatingAFamilyAsksForTheStepUpWhenTheWindowRanOut() = runBlocking {
        val app = app(fresh = false)
        storeOf(app).createFamily("Rivera", "Dana")
        assertEquals(1, app.reasons.size)
        assertTrue(app.reasons.first().contains(app.hub.text(familyhub.app.R.string.stepup_action_family_create)))
    }

    @Test
    fun aCancelledStepUpCreatesNothing() = runBlocking {
        val app = app(fresh = false)
        app.env.verifier.failure = PasskeyError.CANCELLED
        val store = storeOf(app)
        assertThrows<CancellationException> { store.createFamily("Rivera", "Dana") }
        assertEquals(3, app.fake.adminAccounts().size)
    }

    @Test
    fun aFamilyIsDeletedOnlyWithItsNameTyped() = runBlocking {
        val store = storeOf(app())
        store.refreshAccounts()
        val family = store.accounts!!.first { it.name == "Nowak Family" }
        assertThrows<HubError> { store.deleteFamily(family, "Nowak") }
        assertEquals(3, store.accounts?.size)
        store.deleteFamily(family, "Nowak Family")
        assertEquals(2, store.accounts?.size)
    }

    @Test
    fun anOwnersRecoveryLinkShowsInTheListAndIsWithdrawnWithoutError() = runBlocking {
        val app = app()
        val store = storeOf(app)
        store.refreshAccounts()
        fun link() = (store.accounts!!.first { it.id == "acc_kowalscy" }.owners!!.first().recovery as? RecoveryState.Allowed)?.link
        val owner = store.accounts!!.first { it.id == "acc_kowalscy" }.owners!!.first()
        assertNull(link())
        // The Family tab's sheet makes the link on the hub's route; this tab reads the list again afterwards.
        val model = RecoveryModel(app.hub, PersonRef(owner.id, owner.name), RecoveryModel.Route.Hub)
        model.create()
        assertTrue(model.phase is RecoveryModel.Phase.Link)
        store.refreshAccounts()
        assertNotNull(link())
        store.withdrawRecovery(owner)
        assertNull(link())
        // Withdrawing a link that is gone already is not an error.
        store.withdrawRecovery(owner)
    }

    // Modules

    private suspend fun jobState(app: FamilyApp, id: String): JobState = app.hub.call { it.job(id) }.state

    @Test
    fun stoppingAModuleStartsAJobThatEndsWithItStopped() = runBlocking {
        val app = app()
        val store = storeOf(app)
        store.refreshModules()
        val job = store.run(AdminStore.Action.Stop, store.moduleOf("school"))
        assertEquals("stop", job.kind)
        assertFalse(jobState(app, job.id).isDone)
        finishJobs()
        assertEquals(JobState.Succeeded, jobState(app, job.id))
        store.jobEnded()
        assertEquals(ModuleState.Stopped, store.moduleOf("school").state)
    }

    @Test
    fun aModuleActionNamesTheModuleInTheStepUpWords() = runBlocking {
        val app = app(fresh = false)
        val store = storeOf(app)
        store.refreshModules()
        store.run(AdminStore.Action.Rollback, store.moduleOf("school"))
        val reason = app.reasons.first()
        assertTrue(reason, reason.contains(app.hub.text(familyhub.app.R.string.stepup_action_rollback, "“School Diary”")))
    }

    @Test
    fun removingAModuleKeepingItsDataLeavesItKept() = runBlocking {
        val store = storeOf(app())
        store.refreshAll()
        val job = store.remove(store.moduleOf("hello"), wipe = false)!!
        assertEquals("remove", job.kind)
        finishJobs()
        store.jobEnded()
        assertNull(store.module("hello"))
    }

    @Test
    fun aKeptModulesDataIsErasedOnlyWithItsIdTyped() = runBlocking {
        val store = storeOf(app())
        store.refreshAll()
        assertThrows<HubError> { store.wipeKept("weather", "weathe") }
        val job = store.wipeKept("weather", "weather")!!
        assertEquals("wipe", job.kind)
        finishJobs()
        store.jobEnded()
        assertTrue(store.kept.isEmpty())
    }

    @Test
    fun visibilityAndSecretsAreSaved() = runBlocking {
        val store = storeOf(app())
        store.refreshModules()
        store.setVisibility(store.moduleOf("school"), ModuleVisibility(all = false, accounts = listOf("acc_family")))
        assertEquals(ModuleVisibility(all = false, accounts = listOf("acc_family")), store.moduleOf("school").visibility)
        store.saveSecrets(store.moduleOf("school"), mapOf("API_TOKEN" to "value"))
        assertThrows<HubError> { store.saveSecrets(store.moduleOf("school"), mapOf("bad name" to "x")) }
    }

    // Alerts

    @Test
    fun telegramIsSavedAndTheTokenNeverComesBack() = runBlocking {
        val store = storeOf(app())
        store.refreshTelegram()
        assertEquals(false, store.telegram?.tokenSet)
        store.saveTelegram("-1001234567890", "123456:ABCDEFGHIJKLMNOPQRSTUVWXYZ012345678")
        assertEquals("-1001234567890", store.telegram?.chatId)
        assertEquals(true, store.telegram?.tokenSet)
        // An empty token keeps the one that is set.
        store.saveTelegram("-1001234567891", "")
        assertTrue(store.telegram?.tokenSet == true && store.telegram?.chatId == "-1001234567891")
        store.sendTelegramTest()
    }

    @Test
    fun aTestMessageNeedsATokenAndAChat() = runBlocking {
        val store = storeOf(app())
        assertThrows<HubError> { store.sendTelegramTest() }
    }

    @Test
    fun watchingAModuleIsOptimisticAndGoesBackWhenTheStepUpIsCancelled() = runBlocking {
        val app = app()
        val store = storeOf(app)
        store.refreshAll()
        store.refreshTelegram()
        store.setWatched("school", on = true)
        assertEquals(listOf("school"), store.telegram?.watched)
        app.fake.expireStepUp()
        app.env.verifier.failure = PasskeyError.CANCELLED
        assertThrows<CancellationException> { store.setWatched("photos", on = true) }
        assertEquals(listOf("school"), store.telegram?.watched)
        app.env.verifier.failure = null
        store.setWatched("school", on = false)
        assertEquals(true, store.telegram?.watched?.isEmpty())
    }
}
