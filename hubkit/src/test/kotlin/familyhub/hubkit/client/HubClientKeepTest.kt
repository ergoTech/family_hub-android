package familyhub.hubkit.client

import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** A sign-in replaces the session of the person before it on this hub in one step, even with another sign-in at once. */
class HubClientKeepTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun signedIn(person: String, token: String) =
        """{"person":{"id":"$person","name":"$person","role":"member","superadmin":false},""" +
            """"account":{"id":"acc_f","name":"F"},""" +
            """"session":{"id":"ses_$person","token":"$token","kind":"app","expires_at":"2026-12-15T16:40:00.000Z",""" +
            """"idle_timeout_seconds":43200}}"""

    /**
     * A store whose first deletion of `per_a` waits until another thread calls the store, or until [wait] ends: with
     * a `keep()` that reads and deletes outside the client's lock, the second sign-in deletes `per_a` too while the
     * first waits, and each then saves its own person, leaving two sessions on one hub.
     */
    private class GatedStore(private val wait: Long) : SessionStore {
        val inner = InMemorySessionStore()
        private val deletes = AtomicInteger()
        private val other = CountDownLatch(1)
        @Volatile
        private var gate: Thread? = null

        private fun touched() {
            if (gate != null && Thread.currentThread() != gate) other.countDown()
        }

        override fun session(origin: HubOrigin, personId: String): StoredSession? {
            touched()
            return inner.session(origin, personId)
        }

        override fun save(session: StoredSession) {
            touched()
            inner.save(session)
        }

        override fun delete(origin: HubOrigin, personId: String) {
            touched()
            if (personId == "per_a" && deletes.getAndIncrement() == 0) {
                gate = Thread.currentThread()
                other.await(wait, TimeUnit.MILLISECONDS)
            }
            inner.delete(origin, personId)
        }
    }

    @Test
    fun twoSignInsAtOnceLeaveOneSessionOnTheHub() = runBlocking {
        val people = listOf("per_b" to tokenB, "per_c" to "C".repeat(42) + "c")
        val n = AtomicInteger()
        hub.answer { r ->
            when (r.url.encodedPath) {
                "/api/auth/login/finish" -> people[n.getAndIncrement() % 2].let { (p, t) -> json(200, signedIn(p, t)) }
                else -> noContent()
            }
        }
        val store = GatedStore(wait = 1_000)
        val c = hub.client(store, signedIn = true)
        assertEquals("per_a", c.currentSession()?.personId)

        (1..2).map { async(Dispatchers.IO) { c.loginFinish("""{"id":"abc"}""".encodeToByteArray()) } }.awaitAll()

        // One person per hub on this device: the session in use, and only it.
        val kept = c.currentSession()!!
        assertEquals(listOf(kept), store.inner.all)
    }

    @Test
    fun aSignInOfAnotherPersonDeletesTheSessionBeforeIt() = runBlocking {
        hub.answer { json(200, signedIn("per_b", tokenB)) }
        val store = InMemorySessionStore()
        val c = hub.client(store, signedIn = true)
        c.loginFinish("""{"id":"abc"}""".encodeToByteArray())
        assertEquals(listOf("per_b"), store.all.map { it.personId })
        assertEquals(tokenB, c.currentSession()?.token)
    }

    @Test
    fun aSessionThatCannotBeDeletedDoesNotStopTheSignIn() = runBlocking {
        hub.answer { json(200, signedIn("per_b", tokenB)) }
        val inner = InMemorySessionStore()
        val store = object : SessionStore by inner {
            override fun delete(origin: HubOrigin, personId: String) = throw java.io.IOException("disk")
        }
        val c = hub.client(store, signedIn = true)
        c.loginFinish("""{"id":"abc"}""".encodeToByteArray())
        assertEquals(tokenB, c.currentSession()?.token)
        assertEquals(tokenB, inner.session(hub.origin, "per_b")?.token)
    }
}
