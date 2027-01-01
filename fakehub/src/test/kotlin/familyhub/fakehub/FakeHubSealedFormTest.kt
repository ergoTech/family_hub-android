package familyhub.fakehub

import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmMint
import familyhub.hubkit.confirm.ConfirmTrust
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.SealedPrefill
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.push.PushDeviceEntry
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * A form with a field sealed to the device on FakeHub: what the hub answers with it and checks of its submission
 * (`fh:docs/CONTRACT.md`, "Sealed to the device"), and the bundles that "Edit" of a saved login offers. The hub's part of
 * `DeviceFormTests.swift` and `SealedPrefillTests.swift` (`fh:ios/HubKit/Tests/HubKitTests`, family-hub v1.23.0).
 */
class FakeHubSealedFormTest {
    private val clock = Instant.parse("2027-01-15T08:00:00Z")
    private val hub = FakeHub(conditions = FakeHub.Conditions(confirm = true, fcm = true), now = { clock }, stepUpFresh = true)
        .also { it.offerSavedLogins() }
    private val origin = HubOrigin.parse(hub.origin)!!
    private val entry = PushDeviceEntry.make(origin, hub.viewerId()!!)
    private val keyring = DeviceKeyring(InMemoryDeviceKeyStore(), SoftwareDeviceKeys())
    private val record = runBlocking { keyring.enable(entry.deviceId, origin, "Turn on") }

    private val save = TabActionRequest.document("save_login")
    private val edit = TabActionRequest("logins", "k1", "edit")
    private val text = mapOf("site" to "https://login.example.com", "login" to "alice@example.com", "alias" to "example")
    private val secrets = mapOf("password" to "correct horse battery staple")

    private suspend fun register() = hub.registerDevice(
        entry.deviceId,
        DeviceRegistration(
            entry, "org.example.app", record.wire, listOf(ConfirmTrust.FEATURE, ConfirmMint.FEATURE),
            fcmToken = "fcm-token-of-this-phone:0001",
        ),
    )

    private suspend fun binding(form: String) =
        hub.me().let { BundleBinding(origin.string, "school", it.account.id, it.person.id, form) }

    private suspend fun seal(form: String, bound: Map<String, String> = text) =
        keyring.sealBundle(OpenedBundle(secrets, bound), record, binding(form))!!

    private suspend fun form(id: String, opener: TabActionRequest): ModuleForm = hub.form("school", id, "en", opener)

    private suspend fun refusal(block: suspend () -> Unit): HubError? = try {
        block()
        null
    } catch (e: HubError) {
        e
    }

    private suspend fun post(form: String, values: Map<String, String>, opener: TabActionRequest, bundle: String?) =
        hub.submitForm("school", form, "en", FormRequest(values, opener, bundle))

    @Test
    fun theFormListsTheKeysOfThePersonsPhones() = runBlocking {
        assertEquals(emptyList<String>(), form("add", save).device!!.agree)
        register()
        assertEquals(listOf(record.agreeKid), form("add", save).device!!.agree)
        assertNull("a form with no such field", form("note", TabActionRequest.document("add_note")).device)
    }

    @Test
    fun aBundleIsCheckedAndASavedOneIsKeptAsItCame() = runBlocking {
        val bundle = seal("add")
        val unknown = refusal { post("add", text, save, bundle) }!!
        assertEquals("no phone of the person has that key", 400 to HubErrorCode.Invalid, unknown.status to unknown.code)

        register()
        assertEquals(400, refusal { post("add", text, save, "dsealed.v2.x") }!!.status)
        assertEquals("a small bundle cannot bind long text", 400, refusal {
            post("add", text + ("alias" to "x".repeat(1900)), save, bundle)
        }!!.status)
        assertEquals("nothing there is sealed to the device", 400, refusal {
            post("note", mapOf("text" to "Milk"), TabActionRequest.document("add_note"), bundle)
        }!!.status)
        assertEquals("password", refusal { post("add", text, save, null) }!!.refusalField)
        assertNull(hub.savedLoginBundle("k1"))

        val answer = post("add", text, save, bundle)
        assertEquals("Login saved", answer.toast)
        assertEquals(bundle, hub.savedLoginBundle("k1"))
    }

    @Test
    fun editOffersTheStoredBundleAndKeepsItWhenNoneComes() = runBlocking {
        register()
        val bundle = seal("add")
        hub.seedSavedLogin(text, bundle)
        val offered = form("edit", edit)
        assertEquals("add" to bundle, offered.bundle!!.let { it.form to it.value })
        assertEquals(text, offered.fields.filter { it.value != null }.associate { it.key to it.value })
        assertNull("only a saved one's form brings it", form("add", save).bundle)

        post("edit", text, edit, null)
        assertEquals(bundle, hub.savedLoginBundle("k1"))
        val next = seal("edit")
        post("edit", text, edit, next)
        assertEquals(next, hub.savedLoginBundle("k1"))
        assertEquals("edit", form("edit", edit).bundle!!.form)
    }

    /** Each offer is what the app's own check calls it. */
    @Test
    fun theOffersAreWhatTheyAreCalled() = runBlocking {
        register()
        hub.seedSavedLogin(text, seal("add"))
        suspend fun check(offer: FakeHub.PrefillOffer): SealedPrefill.Outcome? {
            hub.offerPrefill(offer)
            val form = form("edit", edit)
            val bundle = form.bundle ?: return SealedPrefill.Outcome.NONE
            SealedPrefill.preflight(form, bundle, record.agreeKid, record.bundlePublic, binding(bundle.form))?.let { return it }
            val opened = keyring.openBundle(bundle.value, record, binding(bundle.form), "Open")
            val result = SealedPrefill.fill(form, form.fields.associate { it.key to it.value.orEmpty() }, opened)
            if (result is SealedPrefill.Result.Filled) assertEquals(secrets, result.values)
            return (result as? SealedPrefill.Result.Refused)?.outcome
        }
        assertNull("filled", check(FakeHub.PrefillOffer.REAL))
        assertEquals(SealedPrefill.Outcome.MISMATCH, check(FakeHub.PrefillOffer.MISMATCH))
        assertEquals(SealedPrefill.Outcome.OTHER, check(FakeHub.PrefillOffer.OTHER))
        assertEquals(SealedPrefill.Outcome.GONE, check(FakeHub.PrefillOffer.GONE))
        assertEquals(SealedPrefill.Outcome.FAIL, check(FakeHub.PrefillOffer.FORGED))
        assertEquals(SealedPrefill.Outcome.NONE, check(FakeHub.PrefillOffer.NONE))
    }

    @Test
    fun logInAsksAConfirmationThatNamesTheSavedBundle() = runBlocking {
        register()
        hub.seedSavedLogin(text, seal("add"))
        val answer = hub.tabAction("school", "en", TabActionRequest("logins", "k1", "log_in"))
        assertNotNull(answer.confirm)
        val waiting = hub.pendingConfirms().single()
        assertEquals("Log in to login.example.com?" to "device", waiting.title to waiting.requires)
        assertTrue(hub.sentPushes().last().device == entry.deviceId)
    }
}
