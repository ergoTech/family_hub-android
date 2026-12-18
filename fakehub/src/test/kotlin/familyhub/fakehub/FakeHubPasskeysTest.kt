package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The passkeys and the device links on the fake hub (`passkeyBegin`, `passkeyFinish`, `renamePasskey`, `deletePasskey`
 * and the device-link routes of `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift`, family-hub v1.11.0; `gk:docs/NATIVE.md`
 * v0.9.0, "Device links" and "Relation to «sign out on other devices» and to deleting a passkey").
 */
class FakeHubPasskeysTest {
    private fun hub() = FakeHub(Scenario.Default, stepUpFresh = true)

    private fun failure(block: suspend () -> Unit): HubError = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e
        }
    }

    private fun credential(id: String) = """{"id":"$id","type":"public-key"}""".encodeToByteArray()

    @Test
    fun aPasskeyIsAddedAfterAStepUpAndTheBeginExcludesTheKeysTheHubHolds() = runBlocking {
        val hub = hub()
        hub.passkeyFinish(credential("cred_one"), null)
        val options = hub.passkeyBegin().json.decodeToString()
        assertTrue(options, options.contains("\"excludeCredentials\":[{\"type\":\"public-key\",\"id\":\"cred_one\"}]"))
        val added = hub.passkeyFinish(credential("cred_two"), "  Kitchen ")
        assertEquals("Kitchen", added.name)
        // Unnamed: "Passkey N", N counting the viewer's keys (the seed's three, cred_one and cred_two make five).
        assertEquals("Passkey 6", hub.passkeyFinish(credential("cred_three"), null).name)
        assertEquals(6, hub.passkeys().size)

        hub.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.passkeyBegin() }.code)
        // The finish asks for it too: the window may run out while the person confirms.
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.passkeyFinish(credential("cred_late"), null) }.code)
    }

    @Test
    fun aCredentialTheHubHoldsIsAConflictAndOneWithoutAnIdDidNotVerify() = runBlocking {
        val hub = hub()
        hub.passkeyFinish(credential("cred_one"), null)
        assertEquals(HubErrorCode.Conflict, failure { hub.passkeyFinish(credential("cred_one"), null) }.code)
        assertEquals(HubErrorCode.Invalid, failure { hub.passkeyFinish("{}".encodeToByteArray(), null) }.code)
    }

    @Test
    fun aRenameTrimsAndRefusesAnEmptyNameAndAKeyThatIsNotTheViewers() = runBlocking {
        val hub = hub()
        val first = hub.passkeys().first()
        assertEquals("Phone", hub.renamePasskey(first.id, " Phone ").name)
        assertEquals("Phone", hub.passkeys().first().name)
        assertEquals(HubErrorCode.Invalid, failure { hub.renamePasskey(first.id, "  ") }.code)
        // Bob's key is not Alice's to rename.
        assertEquals(HubErrorCode.NotFound, failure { hub.renamePasskey("pk_bob", "Mine") }.code)
    }

    @Test
    fun removingAKeyNeedsAStepUpNeverTakesTheLastAndRotates() = runBlocking {
        val hub = hub()
        val otherSessions = hub.sessions().count { !it.current }
        assertTrue("the seed has other sessions to end", otherSessions > 0)
        hub.createDeviceLink()
        hub.deletePasskey("pk_mac")
        assertEquals(listOf("iPhone", "Family Hub AI"), hub.passkeys().map { it.name })
        assertEquals("every other session ended", 0, hub.sessions().count { !it.current })
        assertEquals("the caller goes on", 1, hub.sessions().size)
        assertTrue("the waiting links are withdrawn", hub.deviceLinks().isEmpty())

        assertEquals(HubErrorCode.NotFound, failure { hub.deletePasskey("pk_mac") }.code)
        hub.deletePasskey("pk_iphone")
        assertEquals(HubErrorCode.Conflict, failure { hub.deletePasskey("pk_app") }.code)
        assertEquals(1, hub.passkeys().size)

        val stale = FakeHub(Scenario.Default)
        stale.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { stale.deletePasskey("pk_mac") }.code)
    }

    @Test
    fun aDeviceLinkLastsADayFiveWaitAtMostAndOnlyTheirOwnerSeesThem() = runBlocking {
        var now = Instant.parse("2026-12-18T10:00:00Z")
        val hub = FakeHub(Scenario.Default, now = { now }, stepUpFresh = true)
        val first = hub.createDeviceLink()
        assertEquals(now.plus(Duration.ofHours(24)), first.expiresAt)
        assertTrue(first.url.startsWith("https://hub.example.org/join#t="))
        repeat(4) { hub.createDeviceLink() }
        assertEquals(HubErrorCode.Conflict, failure { hub.createDeviceLink() }.code)
        assertEquals(5, hub.deviceLinks().size)

        hub.deleteDeviceLink(first.id)
        assertEquals(4, hub.deviceLinks().size)
        assertEquals("gone already", HubErrorCode.NotFound, failure { hub.deleteDeviceLink(first.id) }.code)

        // An expired link is not listed and does not count; the sixth can be made again.
        now = now.plus(Duration.ofHours(25))
        assertTrue(hub.deviceLinks().isEmpty())
        hub.grantStepUp()
        hub.createDeviceLink()
        assertEquals(1, hub.deviceLinks().size)
    }

    @Test
    fun aDeviceLinkNeedsAStepUpAndAMemberMakesOneToo() = runBlocking {
        val hub = FakeHub(Scenario.Default)
        hub.expireStepUp()
        assertEquals(HubErrorCode.StepUpRequired, failure { hub.createDeviceLink() }.code)
        val member = FakeHub(Scenario.Member, stepUpFresh = true)
        val link = member.createDeviceLink()
        assertEquals(listOf(link.id), member.deviceLinks().map { it.id })
    }
}
