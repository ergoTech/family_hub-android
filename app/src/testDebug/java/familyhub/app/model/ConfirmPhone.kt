package familyhub.app.model

import familyhub.fakehub.FakeConfirmKind
import familyhub.fakehub.FakeConfirmResult
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.FormMasks
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.InMemoryReceiverPinStore
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.ReceiverPinStore
import familyhub.hubkit.confirm.SoftwareDeviceKeys
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.PushConfirmRef
import familyhub.hubkit.push.PushPublicApi
import familyhub.hubkit.snapshot.HmacSnapshotNames
import familyhub.hubkit.snapshot.SnapshotStore
import familyhub.hubkit.testing.SoftwareSessionCipher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import java.nio.file.Files
import java.time.Instant

/**
 * The app of a person whose phone has confirmation keys and gets the pushes of a [FakeHub] (`ConfirmApp` of
 * `fh:ios/FamilyHubTests/Confirm/ConfirmSheetModelTests.swift`, family-hub v1.23.0): software keys, whose prompts are
 * counted in [prompts]. Runs where it is called.
 *
 * @param keys turn confirmations on at once.
 * @param confirm the hub says `confirm`.
 * @param masks this phone's record of the fields it drew masked.
 */
class ConfirmPhone(
    keys: Boolean = true,
    val pins: ReceiverPinStore = InMemoryReceiverPinStore(),
    client: (FakeHub) -> HubApi = { it },
    public: (FakeHub) -> PushPublicApi = { it },
    confirm: Boolean = true,
    masks: FormMasks = FormMasks(),
) {
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)

    /** The time of the hub and the app. */
    @Volatile var clock: Instant = Instant.parse("2027-01-15T08:00:00Z")

    val fake = FakeHub(conditions = FakeHub.Conditions(confirm = confirm, fcm = true), now = { clock }, stepUpFresh = true)
    val software = SoftwareDeviceKeys()
    val phone = PhoneDevice(
        entries = InMemoryPushEntryStore(),
        keyring = DeviceKeyring(InMemoryDeviceKeyStore(), software),
        publicApi = public(fake),
        bundle = "org.example.familyhub",
        language = { "en" },
        tokens = object : PushTokens {
            override val available = true
            override suspend fun token() = "fcm-token-of-this-phone:0001"
        },
        receivers = pins,
        formMasks = masks,
        scope = scope,
        work = Dispatchers.Unconfined,
    )
    private val snapshots = Files.createTempDirectory("confirm-snapshots-").toFile()
    private val env = FakeAppEnvironment(
        listOf(fake), language = { "en" }, phone = phone, client = client,
        snapshots = SnapshotStore(snapshots, SoftwareSessionCipher(), HmacSnapshotNames(HmacSnapshotNames.makeSalt())),
        snapshotContext = Dispatchers.Unconfined,
    )
    val model = AppModel(object : AppEnvironment by env { override fun now(): Instant = clock }, scope)
    val hub: ActiveHub
    val confirms: PendingConfirms get() = hub.confirms
    val origin = HubOrigin.parse(fake.origin)!!

    /** The titles of the prompts since the keys were made: each lets the phone sign once. */
    val prompts: List<String> get() = software.unlocks

    init {
        runBlocking { model.start().join() }
        hub = model.active!!
        assertEquals(HubState.Ready, hub.state)
        if (keys) turnOn()
    }

    fun close() {
        scope.cancel()
        snapshots.deleteRecursively()
    }

    /** This phone's keys on the hub, as their record. */
    fun record(): DeviceKeyRecord? = runBlocking { phone.confirmKeys(origin, fake.viewerId()!!) }

    fun turnOn() = runBlocking {
        val page = ConfirmKeysModel(hub, phone)
        page.enable().join()
        assertTrue("the hub took the keys: ${page.state}", page.state is ConfirmKeysModel.State.On)
        val record = record()!!
        // The fake module's logins stand for ones saved on this phone: sealed to its keys and signed by them.
        fake.usePhone { bundle, binding ->
            DeviceBundle.seal(bundle.values, bundle.bound, record.agreePublic, binding) { phone.signBundle(record, it) }
        }
        software.unlocks.clear()
    }

    /** The newest confirmation's push to this phone. */
    fun push(): PushConfirmRef {
        val push = fake.sentPushes().last { it.payload.cap != null }
        return PushConfirmRef(origin, push.payload.id, push.device, push.payload.cap!!, push.payload.module, null)
    }

    /** That push, tapped: the sheet, loaded. */
    suspend fun tap(ref: PushConfirmRef = push()): ConfirmSheetModel {
        confirms.openNotified(ref)
        return confirms.sheet!!.also { assertEquals(ref.id, it.id) }
    }

    /** The fake module asks, and its push is tapped. */
    suspend fun ask(kind: FakeConfirmKind): ConfirmSheetModel {
        assertNotNull(fake.askConfirm(kind))
        confirms.closeSheet()
        return tap()
    }

    fun result(sheet: ConfirmSheetModel): FakeConfirmResult = fake.confirmResult(sheet.id)!!

    fun pin(receiver: String, name: String, module: String = "school", identity: String = FakeHub.STRANGER_IDENTITY) =
        ReceiverPin(origin, module, receiver, identity, name, clock).also(pins::save)
}
