package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.IconCache
import familyhub.hubkit.icons.ModuleIcons
import familyhub.hubkit.icons.PngCheck
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.SetupFieldType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

/**
 * What FakeHub answers for the family's modules and their icons: `theOwnerReadsAccessAndAMemberDoesNot`,
 * `thePutStoresAndAnswersLikeTheHub`, `thePutRefusesWhatTheHubRefuses` of `ModuleAccessTests.swift` and
 * `moduleIconsFromAHub` of `IconTests.swift` (`fh:ios/HubKit/Tests/HubKitTests`, family-hub v1.11.0).
 */
class FakeHubModulesTest {
    private val clock = Instant.parse("2026-12-12T12:00:00Z")

    private fun hub(scenario: Scenario = Scenario.Default, stepUpFresh: Boolean = false) =
        FakeHub(scenario, now = { clock }, stepUpFresh = stepUpFresh)

    private fun code(block: suspend () -> Unit): HubErrorCode = runBlocking {
        try {
            block()
            fail("the call should have thrown")
            error("unreachable")
        } catch (e: HubError) {
            e.code
        }
    }

    private val schoolPng by lazy { FakeData.icons.getValue("school").png }

    // Icons

    @Test
    fun theMockIconsAreWhatTheHubHashes() {
        assertEquals("98f7e2d3ca0c09d2", FakeData.icons.getValue("school").hash)
        assertEquals("7f4712f6c774af28", FakeData.icons.getValue("hello").hash)
        FakeData.icons.values.forEach {
            assertEquals(it.hash, PngCheck.hash(it.png))
            assertEquals(PngCheck.Size(128, 128), PngCheck.check(it.png))
        }
    }

    @Test
    fun moduleIconsFromAHub() = runBlocking {
        val icons = ModuleIcons(hub(), IconCache(null))
        // The superadmin sees hello too.
        assertEquals(mapOf("school" to "98f7e2d3ca0c09d2", "hello" to "7f4712f6c774af28"), icons.hashes())
        assertArrayEquals(schoolPng, icons.icon("school", "98f7e2d3ca0c09d2"))
        // A hash that does not match the bytes: refused, and not asked again.
        assertNull(icons.icon("school", "0123456789abcdef"))
        assertNull(icons.icon("photos", "not-a-hash"))
        assertEquals(HubErrorCode.NotFound, code { icons.icon("photos", "1111111111111111") })

        val member = ModuleIcons(hub(Scenario.Member), IconCache(null))
        assertEquals(mapOf("school" to "98f7e2d3ca0c09d2"), member.hashes())
    }

    @Test
    fun aPersonLeftOutOfAModuleGetsNoIconForIt() = runBlocking {
        val hub = hub(stepUpFresh = true)
        hub.setModuleAccess("school", ModuleAccess.selected(emptyList()))
        // The owner, who is the superadmin too, is never left out.
        assertTrue(hub.moduleIcons().containsKey("school"))
        hub.signInAs("per_bob")
        assertFalse(hub.moduleIcons().containsKey("school"))
        assertEquals(HubErrorCode.NotFound, code { hub.moduleIcon("school", "98f7e2d3ca0c09d2") })
    }

    @Test
    fun theIconsNeedASession() {
        assertEquals(HubErrorCode.NoSession, code { hub(Scenario.SignedOut).moduleIcons() })
        assertEquals(HubErrorCode.NoSession, code { hub(Scenario.SignedOut).moduleIcon("school", "98f7e2d3ca0c09d2") })
    }

    @Test
    fun anIconCopyCannotChangeTheOriginal() = runBlocking {
        val h = hub()
        val first = h.moduleIcon("school", "98f7e2d3ca0c09d2")
        first[0] = 0
        assertArrayEquals(schoolPng, h.moduleIcon("school", "98f7e2d3ca0c09d2"))
    }

    @Test
    fun theOfflineAndUnreachableSwitchesReachTheNewCalls() {
        val h = FakeHub(conditions = FakeHub.Conditions(offline = true), now = { clock })
        assertEquals(HubErrorCode.Offline, code { h.moduleIcons() })
        assertEquals(HubErrorCode.Offline, code { h.setup("school") })
        val u = FakeHub(conditions = FakeHub.Conditions(unreachable = true), now = { clock })
        assertEquals(HubErrorCode.Unreachable, code { u.moduleStatus("school") })
    }

    // Access

    @Test
    fun theOwnerReadsAccessAndAMemberDoesNot() = runBlocking {
        assertEquals(listOf(ModuleAccess.All, ModuleAccess.selected(listOf("per_bob"))), hub().account().modules.map { it.access })
        assertTrue(hub(Scenario.Member).account().modules.all { it.access == null })
    }

    @Test
    fun thePutStoresAndAnswersLikeTheHub() = runBlocking {
        val hub = hub(stepUpFresh = true)
        // The owner's id is dropped, duplicates too, and the list is sorted.
        val stored = hub.setModuleAccess("school", ModuleAccess.selected(listOf("per_bob", "per_alice", "per_bob")))
        assertEquals(ModuleAccess.selected(listOf("per_bob")), stored)
        assertEquals(ModuleAccess.selected(listOf("per_bob")), hub.account().modules.first { it.id == "school" }.access)
        assertEquals(listOf("school:selected:per_bob"), hub.receivedAccessChanges())

        assertEquals(ModuleAccess.All, hub.setModuleAccess("school", ModuleAccess.All))
        assertEquals(ModuleAccess.All, hub.account().modules.first { it.id == "school" }.access)
        assertEquals("school:all:", hub.receivedAccessChanges().last())
    }

    @Test
    fun thePutRefusesWhatTheHubRefuses() = runBlocking {
        val hub = hub()
        assertEquals(HubErrorCode.StepUpRequired, code { hub.setModuleAccess("school", ModuleAccess.All) })
        hub.grantStepUp()
        // A person of another family.
        assertEquals(HubErrorCode.Invalid, code { hub.setModuleAccess("school", ModuleAccess.selected(listOf("per_marek"))) })
        assertEquals(HubErrorCode.NotFound, code { hub.setModuleAccess("nope", ModuleAccess.All) })
        // Not visible to the family.
        assertEquals(HubErrorCode.NotFound, code { hub.setModuleAccess("hello", ModuleAccess.All) })
        assertTrue("nothing was stored", hub.receivedAccessChanges().isEmpty())
        val member = hub(Scenario.Member, stepUpFresh = true)
        assertEquals(HubErrorCode.Forbidden, code { member.setModuleAccess("school", ModuleAccess.All) })
        // More people than the hub takes.
        val many = ModuleAccess.selected(List(101) { "per_bob" })
        assertEquals(HubErrorCode.Invalid, code { hub.setModuleAccess("school", many) })
    }

    @Test
    fun aPersonLeftOutDoesNotSeeTheModuleOrItsStatusOrSetup() = runBlocking {
        val hub = hub(stepUpFresh = true)
        hub.signInAs("per_bob")
        assertTrue(hub.account().modules.any { it.id == "photos" })
        assertNotNull(hub.moduleStatus("photos"))
        hub.signInAs("per_alice")
        hub.setModuleAccess("photos", ModuleAccess.selected(emptyList()))
        hub.signInAs("per_bob")
        assertFalse(hub.account().modules.any { it.id == "photos" })
        assertEquals(HubErrorCode.NotFound, code { hub.moduleStatus("photos") })
        assertEquals(HubErrorCode.NotFound, code { hub.setup("photos") })
        // The school is still open to him.
        assertNotNull(hub.moduleStatus("school"))
    }

    // Enable, disable

    @Test
    fun enableAndDisableFlipTheSwitchAndNeedAStepUpAndAnOwner() = runBlocking {
        val hub = hub()
        assertEquals(HubErrorCode.StepUpRequired, code { hub.setModuleEnabled("school", false) })
        hub.grantStepUp()
        hub.setModuleEnabled("school", false)
        assertFalse(hub.account().modules.first { it.id == "school" }.enabled)
        // A tab is for an enabled module.
        assertNull(hub.account().modules.first { it.id == "school" }.tab)
        hub.setModuleEnabled("school", true)
        assertTrue(hub.account().modules.first { it.id == "school" }.enabled)
        assertEquals(HubErrorCode.NotFound, code { hub.setModuleEnabled("hello", true) })
        assertEquals(HubErrorCode.Forbidden, code { hub(Scenario.Member, stepUpFresh = true).setModuleEnabled("school", true) })
    }

    // Setup

    @Test
    fun setupListsTheFieldsAndWhichOnesHoldAValue() = runBlocking {
        val s = hub().setup("school")
        assertEquals(listOf("login", "password"), s.fields.map { it.key })
        assertEquals(listOf(SetupFieldType.Text, SetupFieldType.Secret), s.fields.map { it.type })
        assertTrue(s.fields.all { it.set && it.required })
        assertTrue(s.configured)
        assertNull(s.error)
        assertEquals("Diary login", s.fields[0].label.text("en"))
        assertEquals("Логин дневника", s.fields[0].label.text("ru"))
        assertEquals(HubErrorCode.NotFound, code { hub().setup("nope") })
        assertEquals(HubErrorCode.NotFound, code { hub().setup("hello") })
    }

    @Test
    fun theTroubleScenarioSaysWhyTheDiaryIsNotSetUp() = runBlocking {
        val hub = hub(Scenario.Trouble)
        val s = hub.setup("school")
        assertFalse(s.configured)
        assertEquals("invalid_credentials", s.error)
        assertTrue(s.fields.none { it.set })
        val status = hub.moduleStatus("school")
        assertEquals("The portal refused the saved login.", status.detail)
        assertFalse(status.healthy)
    }

    @Test
    fun aPutOfTheSetupStoresTheValuesAndTheWrongPasswordIsRefusedByThePortal() = runBlocking {
        val hub = hub(Scenario.Trouble, stepUpFresh = true)
        val ok = hub.putSetup("school", mapOf("login" to "ann", "password" to "right"))
        assertTrue(ok.configured)
        assertNull(ok.error)
        assertTrue(hub.moduleStatus("school").healthy)
        val wrong = hub.putSetup("school", mapOf("login" to "ann", "password" to "wrong"))
        assertFalse(wrong.configured)
        assertEquals("invalid_credentials", wrong.error)
        assertFalse(wrong.fields.first { it.key == "password" }.set)
        // Sign-out: every key "".
        val out = hub.putSetup("school", mapOf("login" to "", "password" to ""))
        assertFalse(out.configured)
        assertTrue(out.fields.none { it.set })
    }

    @Test
    fun aPutOfTheSetupRefusesWhatTheHubRefuses() {
        val hub = hub()
        assertEquals(HubErrorCode.StepUpRequired, code { hub.putSetup("school", mapOf("login" to "a")) })
        hub.grantStepUp()
        assertEquals(HubErrorCode.Invalid, code { hub.putSetup("school", mapOf("nokey" to "a")) })
        assertEquals(HubErrorCode.NotFound, code { hub.putSetup("nope", emptyMap()) })
        assertEquals(HubErrorCode.Forbidden, code { hub(Scenario.Member, stepUpFresh = true).putSetup("school", emptyMap()) })
    }

    // Status

    @Test
    fun theStatusSaysWhatIsWrong() = runBlocking {
        val ok = hub().moduleStatus("school")
        assertTrue(ok.configured && ok.healthy)
        assertNull(ok.detail)
        val photos = hub(Scenario.Trouble).moduleStatus("photos")
        assertFalse(photos.healthy)
        assertEquals("The portal does not answer (HTTP 503).", photos.detail)
        assertEquals(HubErrorCode.NotFound, code { hub().moduleStatus("nope") })
        assertEquals(HubErrorCode.NoSession, code { hub(Scenario.SignedOut).moduleStatus("school") })
    }

    @Test
    fun theAccountCarriesTheSetupStepsAndErrorTextsOfTheManifest() = runBlocking {
        val m = hub().account().modules.first { it.id == "school" }
        assertTrue(m.setupSteps.isEmpty() && m.setupErrors.isEmpty())
    }

    // Personal services (the notebook)

    @Test
    fun aPersonalServiceIsSetUpByEachPersonAlone() = runBlocking {
        val alice = hub(Scenario.Personal, stepUpFresh = true)
        val bob = hub(Scenario.PersonalMember, stepUpFresh = true)
        assertEquals(listOf("notes", "photos", "school"), alice.account().modules.map { it.id }.sorted())
        assertFalse(alice.setup("notes").configured)
        val s = bob.setup("notes")
        assertTrue(s.configured)
        assertEquals(listOf("login", "code", "password"), s.fields.map { it.key })
        assertEquals(listOf(true, false, false), s.fields.map { it.set })
        assertTrue(bob.moduleStatus("notes").configured)
        assertFalse(alice.moduleStatus("notes").configured)
        assertTrue(alice.account().leaving.isEmpty())
    }

    @Test
    fun aPersonalSignInGoesFromTheEmailToTheCodeAndThePassword() = runBlocking {
        val hub = hub(Scenario.Personal, stepUpFresh = true)
        val first = hub.putSetup("notes", mapOf("login" to "alice@example.org"))
        assertEquals("code", first.step)
        assertFalse(first.configured)
        // The sealing key is offered for the step that has a sealed field.
        assertEquals("test-only-key-1", first.key?.kid)
        val refused = hub.putSetup("notes", mapOf("code" to "000000"))
        assertEquals("invalid_code", refused.error)
        val noPassword = hub.putSetup("notes", mapOf("code" to "123456"))
        assertEquals("password_required", noPassword.error)
        assertEquals("That code didn't work. Check the email and enter it again.", refused.errorText?.text("en"))
        assertEquals(HubErrorCode.Invalid, code { hub.putSetup("notes", mapOf("password" to "plain")) })
    }

    @Test
    fun aPersonalServiceSwitchedOffOrHiddenCanOnlyBeLeft() = runBlocking {
        val off = hub(Scenario.PersonalOff, stepUpFresh = true)
        assertEquals(listOf("notes"), off.account().leaving.map { it.id })
        assertFalse(off.account().leaving.first().hidden)
        assertTrue(off.account().modules.none { it.id == "notes" })
        // It cannot be set up again while it is off, but the person can sign out.
        assertEquals(HubErrorCode.Other("module_off"), code { off.putSetup("notes", mapOf("login" to "bob@example.org")) })
        val out = off.putSetup("notes", mapOf("login" to "", "code" to "", "password" to ""))
        assertFalse(out.configured)
        assertTrue(off.account().leaving.isEmpty())

        val hidden = hub(Scenario.PersonalHidden)
        assertTrue(hidden.account().leaving.first().hidden)
        val owner = hub(Scenario.PersonalOffOwner)
        assertEquals(listOf("notes"), owner.account().leaving.map { it.id })
        // The owner still sees it among the family's modules, switched off.
        assertEquals(false, owner.account().modules.first { it.id == "notes" }.enabled)
    }

    // Tab pins

    @Test
    fun thePinsStartOnAndAPutChangesTheAccountsPin() = runBlocking {
        val hub = hub()
        assertTrue(hub.discovery().let { (it as familyhub.hubkit.discovery.DiscoveryFetch.Document).document.tabPins })
        assertEquals(true, hub.account().modules.first { it.id == "school" }.tab?.pinned)
        hub.setTabPin("school", false)
        assertEquals(false, hub.account().modules.first { it.id == "school" }.tab?.pinned)
        hub.setTabPin("school", true)
        assertEquals(true, hub.account().modules.first { it.id == "school" }.tab?.pinned)
    }

    @Test
    fun aPinSetOffIsReadBackOff() = runBlocking {
        val hub = hub(Scenario.Default)
        assertEquals(true, hub.account().modules.first { it.id == "school" }.tab?.pinned)
        hub.setTabPin("school", false)
        assertEquals(false, hub.account().modules.first { it.id == "school" }.tab?.pinned)
    }

    @Test
    fun pinsStartOffWhenTheHubSaysSo() = runBlocking {
        val hub = FakeHub(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.StartsOff), now = { clock })
        assertEquals(false, hub.account().modules.first { it.id == "school" }.tab?.pinned)
        hub.setTabPin("school", true)
        assertEquals(true, hub.account().modules.first { it.id == "school" }.tab?.pinned)
    }

    @Test
    fun anOlderHubHasNoPins() = runBlocking {
        val hub = FakeHub(conditions = FakeHub.Conditions(tabPins = FakeHub.TabPinMode.Unsupported), now = { clock })
        assertFalse((hub.discovery() as familyhub.hubkit.discovery.DiscoveryFetch.Document).document.tabPins)
        assertNull(hub.account().modules.first { it.id == "school" }.tab?.pinned)
        assertEquals(HubErrorCode.NotFound, code { hub.setTabPin("school", true) })
    }

    @Test
    fun aPinOfAModuleTheViewerCannotPinIsNotFound() {
        val hub = hub()
        // No tab, no such module, and a module that is switched off or hidden: the same answer.
        assertEquals(HubErrorCode.NotFound, code { hub.setTabPin("photos", true) })
        assertEquals(HubErrorCode.NotFound, code { hub.setTabPin("nope", true) })
        assertEquals(HubErrorCode.NotFound, code { hub.setTabPin("hello", true) })
        assertEquals(HubErrorCode.NoSession, code { hub(Scenario.SignedOut).setTabPin("school", true) })
    }
}
