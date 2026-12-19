package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.Role
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The owner's «Who can use it»: what its row says, and what saving does, on FakeHub and a client that refuses. The cases
 * of `ModuleAccessTests` (`fh:ios/FamilyHubTests/Services/ModuleAccessTests.swift`, family-hub v1.11.0); the wording of
 * the row is checked on the app's strings in `AccessTextTest`.
 */
class ModuleAccessTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    /** A client that refuses every access change with [failure], and counts them. */
    private class Refusing(private val fake: FakeHub, val failure: HubError) : HubApi by fake {
        var calls = 0

        override suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess {
            calls++
            throw failure
        }
    }

    private fun ready(scenario: Scenario = Scenario.Default, client: (FakeHub) -> HubApi = { it }): Pair<ServicesModel, FamilyApp> =
        runBlocking {
            val made = FamilyApp.make(scenario, stepUpFresh = true, client = client).also { app = it }
            ServicesModel(made.hub, quoting = { text, _ -> "“$text”" }).also { it.load() } to made
        }

    private fun member(id: String, name: String, role: Role = Role.Member, you: Boolean = false) =
        Member(id, name, role, Instant.EPOCH, you)

    // The row's words

    @Test
    fun theRowSaysWhoMayUseTheService() {
        val people = listOf(
            member("per_alice", "Alice", Role.Owner, you = true), member("per_bob", "Bob"), member("per_dana", "Dana"),
            member("per_eve", "Eve"), member("per_fay", "Fay"),
        )
        fun words(access: ModuleAccess) = AccessSummary.words(access, people)
        assertEquals(AccessSummary.Words.All, words(ModuleAccess.All))
        assertEquals(AccessSummary.Words.OnlyYou, words(ModuleAccess.selected(emptyList())))
        assertEquals(AccessSummary.Words.YouAnd(listOf("Bob")), words(ModuleAccess.selected(listOf("per_bob"))))
        assertEquals(AccessSummary.Words.YouAnd(listOf("Bob", "Dana")), words(ModuleAccess.selected(listOf("per_bob", "per_dana"))))
        assertEquals(AccessSummary.Words.YouAndMore(3), words(ModuleAccess.selected(listOf("per_bob", "per_dana", "per_eve"))))
        assertEquals(
            AccessSummary.Words.YouAndMore(4),
            words(ModuleAccess.selected(listOf("per_bob", "per_dana", "per_eve", "per_fay"))),
        )
    }

    @Test
    fun aPersonTheFamilyNoLongerHasIsSkipped() {
        val people = listOf(member("per_bob", "Bob"), member("per_dana", "Dana"))
        fun words(ids: List<String>) = AccessSummary.words(ModuleAccess.selected(ids), people)
        assertEquals(AccessSummary.Words.OnlyYou, words(listOf("per_gone")))
        assertEquals(AccessSummary.Words.YouAnd(listOf("Bob")), words(listOf("per_bob", "per_gone")))
        assertEquals(AccessSummary.Words.YouAnd(listOf("Bob", "Dana")), words(listOf("per_bob", "per_gone", "per_dana")))
    }

    @Test
    fun theCardsCarryTheAccessOnlyForTheOwner() {
        val (owner, _) = ready()
        assertEquals(ModuleAccess.All, owner.card("school")?.module?.access)
        assertEquals(ModuleAccess.selected(listOf("per_bob")), owner.card("photos")?.module?.access)
        val (member, _) = ready(Scenario.Member)
        assertTrue(member.cards.isNotEmpty())
        assertTrue("a member has nothing to change", member.cards.all { it.module?.access == null })
    }

    // Saving

    @Test
    fun savingStoresItAndTheAccountIsReadAgain() = runBlocking {
        val (model, app) = ready()
        assertTrue(model.setAccess(model.card("school")!!, ModuleAccess.selected(listOf("per_bob"))))
        assertEquals(ModuleAccess.selected(listOf("per_bob")), model.card("school")?.module?.access)
        assertEquals(ModuleAccess.selected(listOf("per_bob")), app.fake.account().modules.first { it.id == "school" }.access)
        assertEquals(listOf("school:selected:per_bob"), app.fake.receivedAccessChanges())
        assertNull(model.error)
        assertTrue(model.setAccess(model.card("school")!!, ModuleAccess.All))
        assertEquals(ModuleAccess.All, model.card("school")?.module?.access)
    }

    @Test
    fun aCancelledStepUpChangesNothingAndSaysNothing() = runBlocking {
        val (model, app) = ready()
        app.fake.expireStepUp()
        app.env.verifier.failure = PasskeyError.CANCELLED
        assertFalse(model.setAccess(model.card("school")!!, ModuleAccess.selected(emptyList())))
        assertEquals(ModuleAccess.All, model.card("school")?.module?.access)
        assertEquals(ModuleAccess.All, app.fake.account().modules.first { it.id == "school" }.access)
        assertTrue(app.fake.receivedAccessChanges().isEmpty())
        assertNull(model.error)
    }

    @Test
    fun anErrorIsKeptForTheScreenAndNothingChanges() = runBlocking {
        var refusing: Refusing? = null
        val (model, app) = ready(client = { fake ->
            Refusing(fake, HubError(HubErrorCode.Invalid, 400, "bad people")).also { refusing = it }
        })
        assertFalse(model.setAccess(model.card("school")!!, ModuleAccess.selected(listOf("per_bob"))))
        assertEquals(HubErrorCode.Invalid, (model.error as? HubError)?.code)
        assertEquals(ModuleAccess.All, model.card("school")?.module?.access)
        assertTrue(app.fake.receivedAccessChanges().isEmpty())
        assertEquals(1, refusing?.calls)
    }

    @Test
    fun aRateLimitedSaveShowsTheHubsError() = runBlocking {
        val (model, _) = ready(client = { fake -> Refusing(fake, HubError(HubErrorCode.RateLimited, 429, "slow down", retryAfter = 30)) })
        assertFalse(model.setAccess(model.card("school")!!, ModuleAccess.All))
        assertEquals(HubErrorCode.RateLimited, (model.error as? HubError)?.code)
    }
}
