package familyhub.fakehub

import familyhub.hubkit.auth.AppAuthenticator
import familyhub.hubkit.auth.InMemoryAppKeyStore
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.auth.PasskeyException
import familyhub.hubkit.auth.RelyingParty
import familyhub.hubkit.auth.UserVerifier
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.models.InviteKind
import familyhub.hubkit.models.Role
import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SessionToken
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.Signature

/**
 * The fake hub's redemption and sign-in, driven by the real app authenticator (keys in memory, a prompt that always
 * confirms): the options it answers are ones the authenticator takes, and a key it registered signs in.
 */
class FakeHubAuthTest {
    private val hub = FakeHub(Scenario.SignedOut)
    private val keys = InMemoryAppKeyStore()
    private val authenticator = runBlocking {
        val document = (hub.discovery() as DiscoveryFetch.Document).document
        AppAuthenticator(RelyingParty.of(document), keys, Confirming)
    }

    private object Confirming : UserVerifier {
        override suspend fun verifyUser(reason: String) = Unit

        override suspend fun verifyUser(reason: String, signature: Signature): Signature = signature
    }

    private fun failure(block: suspend () -> Unit): HubError = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e
        }
    }

    private fun register(token: String, name: String? = null, family: String? = null) = runBlocking {
        val registration = authenticator.register(hub.registerBegin(token, name, family), reason = "Create")
        hub.registerFinish(registration.credential).also { authenticator.commit(registration.key) }
    }

    @Test
    fun aMemberInviteMakesAMemberWithASessionAndIsUsedOnce() = runBlocking {
        val token = hub.issueMemberInvite("acc_family", "Grandma")
        assertEquals(43, token.length)

        val info = hub.tokenInfo(token)
        assertEquals(InviteKind.Member, info.kind)
        assertEquals("Grandma", info.name)
        assertEquals("Our Family", info.accountName)

        val signedIn = register(token, name = "Grandma")
        assertEquals("Grandma", signedIn.person.name)
        assertEquals(Role.Member, signedIn.person.role)
        assertEquals("Our Family", signedIn.account.name)
        val session = signedIn.session!!
        assertEquals(SessionKind.App, session.kind)
        assertTrue(SessionToken.isWellFormed(session.token))
        assertEquals(signedIn.person.id, hub.viewerId())
        assertEquals("Our Family", hub.viewerFamilyName())
        assertEquals(1, hub.passkeyCount(signedIn.person.id))
        // The session is listed with the app's name and the platform.
        assertEquals("Family Hub AI on Android", hub.sessions().single { it.current }.label)

        assertEquals(HubErrorCode.NotFound, failure { hub.tokenInfo(token) }.code)
    }

    @Test
    fun anOwnerInviteIntoAnEmptyAccountNamesTheFamily() = runBlocking {
        val token = hub.issueOwnerInvite("acc_nowak", "Anna")
        assertFalse(hub.tokenInfo(token).coOwner)
        // The family's name is required for a new account's owner.
        assertEquals(HubErrorCode.Invalid, failure { hub.registerBegin(token, "Anna", null) }.code)

        val signedIn = register(token, name = "Anna", family = "Nowak-Kowalski Family")
        assertEquals(Role.Owner, signedIn.person.role)
        assertEquals("Nowak-Kowalski Family", signedIn.account.name)
    }

    @Test
    fun anOwnerInviteIntoAnAccountWithAnOwnerIsACoOwner() = runBlocking {
        val token = hub.issueOwnerInvite("acc_family", "Eva")
        assertTrue(hub.tokenInfo(token).coOwner)

        val signedIn = register(token, name = "Eva")
        assertEquals(Role.Owner, signedIn.person.role)
        assertEquals("Our Family", signedIn.account.name)
    }

    @Test
    fun aDeviceLinkAddsAPasskeyToItsPersonAndADeviceThatHoldsOneIsConnectedAlready() = runBlocking {
        val before = hub.passkeyCount("per_alice")
        val info = hub.tokenInfo(hub.issueDeviceLink("per_alice"))
        assertEquals(InviteKind.Device, info.kind)
        assertEquals("Alice", info.name)

        val signedIn = register(hub.issueDeviceLink("per_alice"))
        assertEquals("per_alice", signedIn.person.id)
        assertEquals(before + 1, hub.passkeyCount("per_alice"))

        // A second device link lists that passkey in `excludeCredentials`: this device says it is connected.
        val options = hub.registerBegin(hub.issueDeviceLink("per_alice"), null, null)
        try {
            authenticator.register(options, reason = "Create")
            fail("the device holds a key of the person")
        } catch (e: PasskeyException) {
            assertEquals(PasskeyError.ALREADY_REGISTERED, e.error)
        }
    }

    @Test
    fun aRecoveryLinkReplacesEveryPasskeyOfItsPerson() = runBlocking {
        val token = hub.issueRecoveryLink("per_bob", issuerId = "per_alice")
        val info = hub.tokenInfo(token)
        assertEquals(InviteKind.Recovery, info.kind)
        assertEquals("Bob", info.name)
        assertEquals("Alice", info.issuedBy)

        val signedIn = register(token)
        assertEquals("per_bob", signedIn.person.id)
        assertEquals(1, hub.passkeyCount("per_bob"))
    }

    @Test
    fun aRecoveredPersonMeetsTheNoticeOnceWithWhoRestoredTheAccess() = runBlocking {
        val token = hub.issueRecoveryLink("per_bob", issuerId = "per_alice")
        register(token)
        val notice = hub.me().recoveryNotice
        assertEquals("Alice", notice?.by?.name)
        hub.acknowledgeRecoveryNotice()
        assertNull(hub.me().recoveryNotice)
    }

    @Test
    fun aRecoveryLinkWhoseIssuerMayNotRecoverIsDead() {
        // A member may not recover the owner.
        val token = hub.issueRecoveryLink("per_alice", issuerId = "per_bob")
        assertEquals(HubErrorCode.NotFound, failure { hub.tokenInfo(token) }.code)
    }

    @Test
    fun aKeyThatWasRegisteredSignsInAndAnUnknownOneIsRefused() = runBlocking {
        val registered = register(hub.issueDeviceLink("per_bob"))
        hub.logout()
        assertNull(hub.viewerId())

        val assertion = authenticator.assert(hub.loginBegin(), reason = "Sign in")
        val signedIn = hub.loginFinish(assertion.credential)
        assertEquals(registered.person.id, signedIn.person.id)
        assertEquals("per_bob", hub.viewerId())

        val unknown = """{"id":"AAAA","type":"public-key"}""".encodeToByteArray()
        assertEquals(HubErrorCode.Invalid, failure { hub.loginFinish(unknown) }.code)
    }

    @Test
    fun theSignInRoutesAnswerTheSwitches() = runBlocking {
        register(hub.issueDeviceLink("per_bob"))
        val assertion = authenticator.assert(hub.loginBegin(), reason = "Sign in")

        hub.update { it.copy(accessEnded = true) }
        val ended = failure { hub.loginFinish(assertion.credential) }
        assertEquals(HubErrorCode.AccessEnded, ended.code)
        assertEquals(403, ended.status)

        hub.update { it.copy(accessEnded = false, rateLimited = true, retryAfter = 30) }
        val limited = failure { hub.tokenInfo(hub.issueDeviceLink("per_bob")) }
        assertEquals(HubErrorCode.RateLimited, limited.code)
        assertEquals(429, limited.status)
        assertEquals(30, limited.retryAfter)
        assertEquals(HubErrorCode.RateLimited, failure { hub.loginBegin() }.code)
    }

    @Test
    fun aStepUpListsOnlyTheViewersKeysAndGrantsAFreshStepUp() = runBlocking {
        // A key of Bob's, then Alice's: Alice is the viewer.
        register(hub.issueDeviceLink("per_bob"))
        register(hub.issueDeviceLink("per_alice"))
        hub.expireStepUp()
        assertNull(hub.me().stepUpUntil)

        val options = hub.stepUpBegin()
        // The authenticator signs with a listed key only: Alice's, without asking whose.
        val assertion = authenticator.assert(options, reason = "Confirm")
        assertEquals("Alice", assertion.key.userName)
        val stepUp = hub.stepUpFinish(assertion.credential)

        assertEquals(stepUp.stepUpUntil, hub.me().stepUpUntil)
    }

    @Test
    fun aStepUpWithAnotherPersonsKeyOrWithoutASessionIsRefused() = runBlocking {
        register(hub.issueDeviceLink("per_bob"))
        val bobs = authenticator.assert(hub.stepUpBegin(), reason = "Confirm").credential
        register(hub.issueDeviceLink("per_alice"))
        hub.expireStepUp()

        assertEquals(HubErrorCode.Invalid, failure { hub.stepUpFinish(bobs) }.code)
        assertNull(hub.me().stepUpUntil)

        hub.logout()
        val error = failure { hub.stepUpBegin() }
        assertEquals(HubErrorCode.NoSession, error.code)
        assertEquals(401, error.status)
    }

    @Test
    fun anUnknownTokenIsDead() {
        val error = failure { hub.tokenInfo("x".repeat(43)) }
        assertEquals(HubErrorCode.NotFound, error.code)
        assertEquals(404, error.status)
        assertEquals(HubErrorCode.NotFound, failure { hub.registerBegin("x".repeat(43), "A", null) }.code)
    }

    @Test
    fun theHubsRelyingPartyIsItsHost() {
        assertEquals("hub.example.org", authenticator.relyingParty.id)
        assertEquals(HubOrigin.parse(FakeHub.DEFAULT_ORIGIN), authenticator.relyingParty.origin)
    }
}
