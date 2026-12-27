package familyhub.fakehub

import familyhub.hubkit.auth.AppAttest
import familyhub.hubkit.auth.AppConnectCallback
import familyhub.hubkit.auth.AppConnectPkce
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.InviteKind
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.Instant

/** App connect on the fake hub (the `FakeHub` cases of `AppConnectFlowTests.swift`, family-hub `8b0179f`). */
class FakeHubAppConnectTest {
    private var now = Instant.ofEpochSecond(1_800_000_000)
    private val pkce = AppConnectPkce.make()

    private fun hub(conditions: FakeHub.Conditions = FakeHub.Conditions(appConnect = true)) =
        FakeHub(Scenario.SignedOut, conditions, now = { now })

    private fun refusal(hub: FakeHub, code: String, verifier: String = pkce.verifier): HubErrorCode =
        assertThrows(HubError::class.java) { runBlocking { hub.exchangeAppConnect(code, verifier) } }.code

    @Test
    fun aGrantIsExchangedOnceForADeviceLink() = runBlocking {
        val hub = hub()
        val code = hub.issueAppConnectGrant(pkce.challenge, "per_alice")
        val grant = hub.exchangeAppConnect(code, pkce.verifier)

        val info = hub.tokenInfo(grant.token)
        assertEquals(InviteKind.Device, info.kind)
        assertEquals("Alice", info.name)
        assertEquals(now.plusSeconds(600), grant.expiresAt)
        // A second use fails the same way as an unknown code.
        assertEquals(HubErrorCode.NotFound, refusal(hub, code))
    }

    @Test
    fun aWrongVerifierDoesNotUseTheGrantUp() {
        val hub = hub()
        val code = hub.issueAppConnectGrant(pkce.challenge, "per_alice")
        assertEquals(HubErrorCode.NotFound, refusal(hub, code, AppConnectPkce.make().verifier))
        assertEquals(HubErrorCode.NotFound, refusal(hub, "x"))
        runBlocking { hub.exchangeAppConnect(code, pkce.verifier) }
    }

    @Test
    fun aGrantLivesTwoMinutes() {
        val hub = hub()
        val code = hub.issueAppConnectGrant(pkce.challenge, "per_alice")
        now = now.plusSeconds(121)
        assertEquals(HubErrorCode.NotFound, refusal(hub, code))
    }

    @Test
    fun atMostFiveLiveGrantsPerPerson() {
        val hub = hub()
        repeat(5) { hub.issueAppConnectGrant(pkce.challenge, "per_alice") }
        val e = assertThrows(HubError::class.java) { hub.issueAppConnectGrant(pkce.challenge, "per_alice") }
        assertEquals(HubErrorCode.Conflict, e.code)
    }

    @Test
    fun aHubThatWantsAnAttestationRefusesTheExchangeAndKeepsTheGrant() {
        val hub = hub(FakeHub.Conditions(appConnect = true, androidKeyAttestation = true))
        val code = hub.issueAppConnectGrant(pkce.challenge, "per_alice")
        assertEquals(HubErrorCode.AttestationInvalid, refusal(hub, code))
        hub.update { it.copy(androidKeyAttestation = false) }
        runBlocking { hub.exchangeAppConnect(code, pkce.verifier) }
    }

    @Test
    fun anAttestationOverThisHubCodeAndVerifierIsAccepted() = runBlocking {
        val hub = hub(FakeHub.Conditions(appConnect = true, appAttest = true, androidKeyAttestation = true))
        val code = hub.issueAppConnectGrant(pkce.challenge, "per_alice")
        val attester = FakeAppAttester()
        fun attest(origin: String = hub.origin, code: String, verifier: String = pkce.verifier) =
            attester.attest(AppAttest.clientDataHash(origin, code, verifier))

        val other = AppConnectPkce.make().verifier
        for (attestation in listOf(attest("https://other.example.org", code), attest(code = "B".repeat(43)), attest(code = code, verifier = other))) {
            val e = assertThrows(HubError::class.java) { runBlocking { hub.exchangeAppConnect(code, pkce.verifier, attestation) } }
            assertEquals(HubErrorCode.AttestationInvalid, e.code)
        }
        attester.behavior = FakeAppAttester.Behavior.AttestsGarbage
        val garbage = attest(code = code)
        val e = assertThrows(HubError::class.java) { runBlocking { hub.exchangeAppConnect(code, pkce.verifier, garbage) } }
        assertEquals(HubErrorCode.AttestationInvalid, e.code)

        attester.behavior = FakeAppAttester.Behavior.Attests
        val grant = hub.exchangeAppConnect(code, pkce.verifier, attest(code = code))
        assertEquals(InviteKind.Device, hub.tokenInfo(grant.token).kind)
    }

    /** Apple's attestation alone: whatever an Android app sends is refused. */
    @Test
    fun aHubWithAppAttestAloneRefusesAndroidsAttestation() {
        val hub = hub(FakeHub.Conditions(appConnect = true, appAttest = true))
        val code = hub.issueAppConnectGrant(pkce.challenge, "per_alice")
        val attestation = FakeAppAttester().attest(AppAttest.clientDataHash(hub.origin, code, pkce.verifier))
        val e = assertThrows(HubError::class.java) { runBlocking { hub.exchangeAppConnect(code, pkce.verifier, attestation) } }
        assertEquals(HubErrorCode.AttestationInvalid, e.code)
    }

    @Test
    fun thePageNamesItselfAsTheIssuerInBothCallbacks() {
        val hub = FakeHub(origin = "https://demo.example.net:8443")
        val code = "A".repeat(43)
        val approved = hub.appConnectCallback("familyhub", pkce.state, code)
        assertEquals("familyhub://connect?code=$code&state=${pkce.state}&iss=https%3A%2F%2Fdemo.example.net%3A8443", approved)
        val cancelled = hub.appConnectCallback("familyhub", pkce.state, code = null)
        val origin = HubOrigin.parse(hub.origin)!!
        assertEquals(AppConnectCallback.Cancelled(origin), AppConnectCallback.read(cancelled, "familyhub", pkce.state, origin))
    }
}
