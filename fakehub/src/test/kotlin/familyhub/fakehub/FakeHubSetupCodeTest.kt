package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * FakeHub's setup codes: the linked-device sample, the hub's refusal of a code's key, and `has_setup`
 * (`FakeHubSetupCodeTests.swift` of `fh:ios/HubKit/Tests/HubKitTests/Fakes/`, family-hub v1.24.0).
 */
class FakeHubSetupCodeTest {
    private fun code(block: suspend () -> Unit): HubErrorCode = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e.code
        }
    }

    @Test
    fun theAccountSaysWhichModulesHaveASetup() = runBlocking {
        val hub = FakeHub()
        assertTrue(hub.account().modules.all { it.hasSetup == true })
        // The demo's pets have nothing to set up; its school diary has a login.
        val demo = FakeHub(Scenario.Demo).account().modules.associate { it.id to it.hasSetup }
        assertEquals(false, demo["pets"])
        assertEquals(true, demo["school"])
        hub.offerSetupCode()
        val linked = hub.account().modules.single { it.id == FakeSetupCode.ID }
        assertTrue(linked.hasSetup == true && linked.isPersonal && linked.enabled)
    }

    @Test
    fun thePhoneStepMovesOnToTheCodeThenTheOtherDeviceLinks() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.offerSetupCode(SetupCodeLinking.Manual)
        val first = hub.setup(FakeSetupCode.ID)
        assertTrue(first.step == "phone" && first.codes.isEmpty() && !first.configured)
        val pair = hub.putSetup(FakeSetupCode.ID, mapOf("phone" to "+48 600 000 000"))
        assertEquals("pair", pair.step)
        assertEquals(mapOf(FakeSetupCode.FIELD to FakeSetupCode.CODE), pair.codes)
        // Reads never link it with Manual, and a PUT with no values changes nothing.
        repeat(3) { assertEquals("pair", hub.setup(FakeSetupCode.ID).step) }
        assertEquals("pair", hub.putSetup(FakeSetupCode.ID, emptyMap()).step)
        hub.linkSetupCode()
        val done = hub.setup(FakeSetupCode.ID)
        assertTrue(done.configured && done.codes.isEmpty())
        assertEquals(listOf("linked:phone", "linked:"), hub.receivedSetupPuts())
    }

    @Test
    fun readsLinkItWithAfterReads() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.offerSetupCode(SetupCodeLinking.AfterReads(2))
        hub.putSetup(FakeSetupCode.ID, mapOf("phone" to "1"))
        assertEquals("pair", hub.setup(FakeSetupCode.ID).step)
        assertTrue(hub.setup(FakeSetupCode.ID).configured)
    }

    @Test
    fun aCodesKeyIsRefusedAndASignOutSendsTheOthers() = runBlocking {
        val hub = FakeHub(stepUpFresh = true)
        hub.offerSetupCode(SetupCodeLinking.Manual)
        hub.putSetup(FakeSetupCode.ID, mapOf("phone" to "1"))
        assertEquals(HubErrorCode.Invalid, code { hub.putSetup(FakeSetupCode.ID, mapOf(FakeSetupCode.FIELD to FakeSetupCode.CODE)) })
        assertEquals(HubErrorCode.Invalid, code { hub.putSetup(FakeSetupCode.ID, mapOf("phone" to "", FakeSetupCode.FIELD to "")) })
        val cleared = hub.putSetup(FakeSetupCode.ID, mapOf("phone" to ""))
        assertTrue(cleared.step == "phone" && !cleared.configured)
        assertFalse(cleared.fields.single { it.key == "phone" }.set)
    }
}
