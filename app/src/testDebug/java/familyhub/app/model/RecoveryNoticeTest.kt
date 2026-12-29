package familyhub.app.model

import familyhub.app.R
import familyhub.fakehub.Scenario
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** O10: the access-restored notice lists the person's own assistant connections. */
class RecoveryNoticeTest {
    private var app: FamilyApp? = null

    @After
    fun tearDown() {
        app?.close()
    }

    private fun app(scenario: Scenario, stepUpFresh: Boolean = false) = FamilyApp.make(scenario, stepUpFresh).also { app = it }

    @Test
    fun aNoticeWithConnectionsListsOnlyTheOwnAndNamesTheService() = runBlocking {
        val app = app(Scenario.Member)
        val lines = app.hub.ownConnections()
        assertEquals(1, lines.size)
        assertEquals("Claude", lines.first().assistantName)
        assertTrue(lines.first().service("en").isNotEmpty())
    }

    @Test
    fun theNoticeHandsOverTheConnectionsAndDisconnectAllEndsThem() = runBlocking {
        val app = app(Scenario.Member)
        app.fake.leaveRecoveryNotice("per_bob", "per_alice")
        app.hub.refreshMe()
        assertNotNull(app.hub.me?.recoveryNotice)

        val shown = async(start = CoroutineStart.UNDISPATCHED) { app.hub.showRecoveryNotice() }
        val notice = app.model.notice!!
        assertEquals(app.hub.text(R.string.recovery_notice_title), notice.title)
        assertTrue(notice.message.contains("Alice"))
        assertEquals(1, notice.connections.size)
        notice.disconnectAll()
        assertTrue(app.hub.ownConnections().isEmpty())
        assertEquals("the fake hub asks for no step-up here; a real one's covers the lot", 0, app.reasons.size)
        // The hub is told only once the person closed the notice.
        assertNotNull(app.fake.me().recoveryNotice)
        notice.close()
        shown.await()
        assertNull(app.model.notice)
        assertNull(app.hub.me?.recoveryNotice)
        assertNull(app.fake.me().recoveryNotice)
    }

    @Test
    fun aNoticeWithoutConnectionsStillShowsTheWords() = runBlocking {
        val app = app(Scenario.Fresh)
        app.fake.leaveRecoveryNotice("per_alice", "per_alice")
        app.hub.refreshMe()
        val shown = async(start = CoroutineStart.UNDISPATCHED) { app.hub.showRecoveryNotice() }
        val notice = app.model.notice!!
        assertEquals(app.hub.text(R.string.recovery_notice_title), notice.title)
        assertTrue(notice.connections.isEmpty())
        notice.close()
        shown.await()
    }

    @Test
    fun aMissingConnectionCountsAsDone() = runBlocking {
        val app = app(Scenario.Member, stepUpFresh = true)
        app.hub.disconnectAll(listOf("grt_gone"))
    }

    @Test
    fun aNoticeIsNotShownTwiceAtOnce() = runBlocking {
        val app = app(Scenario.Member)
        app.fake.leaveRecoveryNotice("per_bob", "per_alice")
        app.hub.refreshMe()
        val first = async(start = CoroutineStart.UNDISPATCHED) { app.hub.showRecoveryNotice() }
        val shown = app.model.notice!!
        // A second call while the first is open leaves at once, and does not replace what is on screen.
        app.hub.showRecoveryNotice()
        assertTrue(app.model.notice === shown)
        shown.close()
        first.await()
    }
}
