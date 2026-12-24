package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.Scenario
import familyhub.hubkit.models.AuditEntry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * F11: the cases of the suite `AuditModelTests` of `fh:ios/FamilyHubTests/Family/LogAndDeleteTests.swift` (family-hub
 * v1.11.0) on a `FakeHub`.
 */
class AuditModelTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false) =
        FamilyApp.make(scenario, stepUpFresh).also { app = it }

    private fun entry(id: String, action: String, at: Instant, actor: String? = null, actorName: String? = null) =
        AuditEntry(id = id, at = at, action = action, actorId = actor, actorName = actorName)

    @Test
    fun anOwnerSeesTheFamilysLogANamedActorAndTheSystem() = runBlocking {
        val app = app()
        val model = AuditModel(app.hub, AuditScope.Family)
        model.load()
        val entries = model.entries!!
        // The five entries the family has from the start, and the device's own (it was connected for this test);
        // the hub's system entries are not here.
        val seeded = entries.filter { it.id.startsWith("a") }
        assertEquals(5, seeded.size)
        assertTrue(entries.none { it.action == "admin.setup-link" || it.action == "module.deploy" || it.action == "account.create" })
        assertFalse(model.isMine)
        assertEquals("Alice", model.who(entries[0]))
        val system = entry("x", "admin.setup-link", Instant.now())
        assertNull("the page says «System»", model.who(system))
        assertFalse(model.hasMore)
    }

    @Test
    fun aMemberSeesTheirOwnEntriesWithTheIntroTitle() = runBlocking {
        val model = AuditModel(app(Scenario.Member).hub, AuditScope.Family)
        model.load()
        assertTrue(model.isMine)
        assertEquals(R.string.audit_mine_title, model.title)
        assertEquals(R.string.audit_empty_mine, model.emptyText)
        assertTrue(model.entries!!.all { it.actorId == "per_bob" || it.target == "per_bob" || it.action == "oauth.grant.create" })
    }

    @Test
    fun theSuperadminReadsTheHubsLog() = runBlocking {
        val model = AuditModel(app().hub, AuditScope.Hub)
        model.load()
        assertEquals(R.string.audit_admin_title, model.title)
        assertEquals(R.string.audit_empty_admin, model.emptyText)
        assertTrue(model.entries!!.isNotEmpty())
        assertTrue(model.entries!!.none { it.action == "auth.login" })
    }

    @Test
    fun theFamilysLogHasItsOwnTitles() = runBlocking {
        val model = AuditModel(app().hub, AuditScope.Family)
        assertEquals(R.string.audit_account_title, model.title)
        assertEquals(R.string.audit_empty_account, model.emptyText)
    }

    @Test
    fun pagesWhileAFullPageComesBack() = runBlocking {
        val app = app(stepUpFresh = true)
        // 60 more entries: an invite made each time.
        repeat(60) { app.fake.createInvite("Guest $it") }
        val model = AuditModel(app.hub, AuditScope.Family)
        model.load()
        assertEquals(50, model.entries!!.size)
        assertTrue(model.hasMore)
        model.loadMore()
        assertTrue(model.entries!!.size > 50)
        assertFalse(model.hasMore)
        val ids = model.entries!!.map { it.id }
        assertEquals("no entry twice", ids.size, ids.toSet().size)
        assertEquals("newest first", ids.sortedDescending(), ids)
    }

    @Test
    fun aNewReadStartsFromTheNewestPageAgain() = runBlocking {
        val app = app(stepUpFresh = true)
        repeat(60) { app.fake.createInvite("Guest $it") }
        val model = AuditModel(app.hub, AuditScope.Family)
        model.load()
        // More was read, then the list is read again: it is the newest page alone, and «Show more» is offered again.
        model.loadMore()
        val longer = model.entries!!.size
        model.load()
        assertEquals(50, model.entries!!.size)
        assertTrue(longer > 50)
        assertTrue(model.hasMore)
    }

    @Test
    fun knownActionsHaveTheWebsWordsAndUnknownOnesShowThemselves() {
        for (action in listOf(
            "auth.device-link.create", "auth.device-link.revoke", "auth.device", "auth.session.revoke",
            "account.recovery.create", "account.recovery.revoke", "auth.recover", "admin.issue-link",
        )) {
            assertNotNull(action, AuditModel.words(action))
        }
        assertEquals(R.string.audit_action_auth_login, AuditModel.words("auth.login"))
        assertEquals(R.string.audit_action_auth_recover, AuditModel.words("auth.recover"))
        assertNull(AuditModel.words("future.thing"))
    }

    @Test
    fun everyActionWordHasItsAction() {
        // The words the app has for the log (`audit_action_*`) and the actions that name them are the same set, and each
        // action's key is its name with dots and dashes as underscores: a word added to the strings has an action.
        val fields = R.string::class.java.fields.filter { it.name.startsWith("audit_action_") }.associate { it.name to it.getInt(null) }
        assertEquals(fields.size, AuditActions.words.size)
        for ((action, id) in AuditActions.words) {
            val name = "audit_action_" + action.replace('.', '_').replace('-', '_')
            assertEquals(action, fields[name], id)
        }
    }

    @Test
    fun tilesFollowTheActionsPrefix() {
        assertEquals(R.drawable.ic_key, AuditModel.look("auth.login").icon)
        assertEquals("green", AuditModel.look("oauth.grant.create").color.wire)
        assertEquals("blue", AuditModel.look("module.deploy").color.wire)
        assertEquals("indigo", AuditModel.look("account.recovery.create").color.wire)
        assertEquals("orange", AuditModel.look("admin.setup-link").color.wire)
        assertEquals(R.drawable.ic_history, AuditModel.look("other").icon)
        assertEquals("gray", AuditModel.look("other").color.wire)
    }

    @Test
    fun daysAreTodayYesterdayOrTheDate() {
        val zone: ZoneId = ZoneOffset.UTC
        val now = Instant.parse("2026-12-08T12:00:00Z")
        assertEquals(AuditDay.Today, AuditModel.day(now.minusSeconds(3600), now, zone))
        assertEquals(AuditDay.Yesterday, AuditModel.day(now.minusSeconds(86_400), now, zone))
        val older = AuditModel.day(now.minusSeconds(3 * 86_400), now, zone) as AuditDay.On
        assertEquals("2026-12-05", older.date.toString())
        // Midnight is the line between days, in the viewer's zone.
        assertEquals(AuditDay.Today, AuditModel.day(Instant.parse("2026-12-08T00:00:00Z"), now, zone))
        assertEquals(AuditDay.Yesterday, AuditModel.day(Instant.parse("2026-12-07T23:59:59Z"), now, zone))
    }

    @Test
    fun entriesAreGroupedByLocalDayInOrder() = runBlocking {
        val model = AuditModel(app().hub, AuditScope.Family)
        model.load()
        val now = Instant.now()
        val groups = model.groups(now, ZoneOffset.UTC)
        assertTrue(groups.isNotEmpty())
        assertEquals(model.entries!!.map { it.id }, groups.flatMap { g -> g.entries.map { it.id } })
        assertEquals(groups.map { it.date }.distinct(), groups.map { it.date })
        assertEquals(AuditDay.Today, groups.first().day)
    }
}
