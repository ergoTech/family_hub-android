package familyhub.app.model

import familyhub.fakehub.FakeHub
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.InMemoryAppKeyStore
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.SignedIn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The pending key's settling (`SignInCoordinator.swift`, NATIVE.md "Registration"), on `FakeHub` with the real app
 * authenticator: a finish the hub took commits the key, a refused registration discards it, a sign-in with a key the hub
 * never took (`invalid`) falls back to the older key once, and any other answer to a sign-in keeps the pending key.
 */
class SignInCoordinatorTest {
    private val hub = FakeHub(Scenario.SignedOut)
    private val keys = InMemoryAppKeyStore()
    private val authenticator = runBlocking {
        val document = (hub.discovery() as DiscoveryFetch.Document).document
        AppAuthenticator(RelyingParty.of(document), keys, FakeUserVerifier())
    }

    private fun register(token: String) = runBlocking {
        SignInCoordinator.register(hub, authenticator, token, name = null, accountName = null, reason = "Create")
    }

    @Test
    fun aRegistrationTheHubTookKeepsItsKey() {
        register(hub.issueDeviceLink("per_bob"))

        assertFalse(keys.allKeys().single().isPending)
    }

    @Test
    fun aRegistrationTheHubRefusedDiscardsItsKey() = runBlocking {
        // The hub answers the finish `404`: the link was used meanwhile.
        val refusing = object : HubApi by hub {
            override suspend fun registerFinish(credential: ByteArray): SignedIn =
                throw HubError(HubErrorCode.NotFound, 404, "invalid or expired token")
        }
        try {
            SignInCoordinator.register(refusing, authenticator, hub.issueDeviceLink("per_bob"), null, null, "Create")
            fail("the hub refused")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.NotFound, e.code)
        }
        assertEquals(emptyList<Any>(), keys.allKeys())
    }

    @Test
    fun aRegistrationWithoutAnAnswerKeepsItsKeyPending() = runBlocking {
        val silent = object : HubApi by hub {
            override suspend fun registerFinish(credential: ByteArray): SignedIn = throw HubError.unreachable()
        }
        try {
            SignInCoordinator.register(silent, authenticator, hub.issueDeviceLink("per_bob"), null, null, "Create")
            fail("the hub did not answer")
        } catch (e: HubError) {
            assertEquals(HubErrorCode.Unreachable, e.code)
        }
        assertTrue(keys.allKeys().single().isPending)
    }

    @Test
    fun aSignInWithAPendingKeyTheHubNeverTookFallsBackToTheOlderKey() = runBlocking {
        keysWithALostRegistration()

        val signedIn = SignInCoordinator.signIn(hub, authenticator, reason = "Sign in")

        assertEquals("per_bob", signedIn.person.id)
        // The pending key was discarded; the one the hub knows is left.
        assertFalse(keys.allKeys().single().isPending)
    }

    @Test
    fun aRateLimitedSignInKeepsThePendingKey() = runBlocking {
        assertTheSignInKeepsThePendingKey(HubError(HubErrorCode.RateLimited, 429, "too many requests", retryAfter = 30))
    }

    @Test
    fun aSignInWhoseAccessEndedKeepsThePendingKey() = runBlocking {
        assertTheSignInKeepsThePendingKey(HubError(HubErrorCode.AccessEnded, 403, "access ended"))
    }

    @Test
    fun aSignInAnsweredNotFoundKeepsThePendingKey() = runBlocking {
        assertTheSignInKeepsThePendingKey(HubError(HubErrorCode.NotFound, 404, "not found"))
    }

    @Test
    fun aSignInWithoutAnAnswerKeepsThePendingKey() = runBlocking {
        assertTheSignInKeepsThePendingKey(HubError.unreachable())
    }

    /** `login/finish` answers [error]: the sign-in fails with it, and the pending key and the older one both stay. */
    private suspend fun assertTheSignInKeepsThePendingKey(error: HubError) {
        keysWithALostRegistration()
        val answering = object : HubApi by hub {
            override suspend fun loginFinish(credential: ByteArray): SignedIn = throw error
        }

        try {
            SignInCoordinator.signIn(answering, authenticator, reason = "Sign in")
            fail("the hub answered ${error.code}")
        } catch (e: HubError) {
            assertEquals(error.code, e.code)
        }
        assertEquals(listOf(false, true), keys.allKeys().map { it.isPending }.sorted())
    }

    /**
     * A key the hub took, then a second registration whose answer was lost: its key stays pending, and the hub never
     * took it. A recovery link, because a device link's options exclude the key this phone already has.
     */
    private suspend fun keysWithALostRegistration() {
        register(hub.issueDeviceLink("per_bob"))
        val lost = hub.issueRecoveryLink("per_bob", issuerId = "per_alice")
        authenticator.register(hub.registerBegin(lost, null, null), "Create")
        assertEquals(2, keys.allKeys().size)
        hub.logout()
    }
}
