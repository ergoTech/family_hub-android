package familyhub.app

import android.util.Log
import familyhub.app.model.ActiveHub
import familyhub.app.model.AppModel
import familyhub.app.model.ConfirmKeysModel
import familyhub.app.model.HubState
import familyhub.app.model.PhoneDevice
import familyhub.app.model.PushTokens
import familyhub.fakehub.FakeConfirmKind
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.AgreementKey
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceBundleOpener
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyProvider
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.DeviceKeyring
import familyhub.hubkit.confirm.InMemoryDeviceKeyStore
import familyhub.hubkit.confirm.ReceiverPin
import familyhub.hubkit.confirm.UnlockedDeviceKeys
import familyhub.hubkit.push.InMemoryPushEntryStore
import familyhub.hubkit.push.PushConfirmRef
import kotlinx.coroutines.delay
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * `fakeConfirm` for a phone with confirmation keys (`confirmDemo` of `fh:ios/FamilyHub/App/DebugLaunch.swift`, family-hub
 * v1.23.0): software keys whose prompt says yes at once, made and registered as «Confirm on this device» does, then the fake
 * module asks and the sheet opens as from its tapped push.
 */
internal class DebugConfirms(private val hub: FakeHub, private val name: String) {
    /** This phone as a device of the fake hub. */
    val phone = PhoneDevice(
        entries = InMemoryPushEntryStore(),
        keyring = DeviceKeyring(InMemoryDeviceKeyStore(), DebugDeviceKeys()),
        publicApi = hub,
        bundle = BuildConfig.APPLICATION_ID,
        language = { "en" },
        tokens = object : PushTokens {
            override val available = true
            override suspend fun token() = "fcm-token-of-the-fake-launch:0001"
        },
    )

    suspend fun ask(model: AppModel) {
        val active = signedIn(model) ?: return Unit.also { Log.w(TAG, "fakeConfirm '$name': no hub to ask: ignored") }
        val origin = HubOrigin.parse(hub.origin)!!
        ConfirmKeysModel(active, phone).enable().join()
        val record = phone.confirmKeys(origin, hub.viewerId()!!)
            ?: return Unit.also { Log.w(TAG, "fakeConfirm '$name': the hub did not take the keys") }
        // The fake module's logins stand for ones the person saved on this phone: sealed and signed by its keys.
        hub.usePhone { bundle, binding ->
            DeviceBundle.seal(bundle.values, bundle.bound, record.agreePublic, binding) { phone.signBundle(record, it) }
        }
        val asked = if (name.startsWith("pair")) {
            when (name) {
                "pair", "pair-twin" -> phone.codes.keep(FakeHub.PAIRING_CODE, origin, MODULE, Instant.now())
                "pair-mismatch" -> phone.codes.keep(FakeHub.STRANGER_CODE, origin, MODULE, Instant.now())
            }
            if (name == "pair-twin") trustStranger(origin, "rcv_mac_0", FakeHub.PAIRING_NAME)
            hub.askPairing()
        } else {
            if (name == "changed") trustStranger(origin, "rcv_mac_1", "Mac (Paseo)")
            if (name == "twin") trustStranger(origin, "rcv_mac_0", "Mac (Paseo)")
            hub.askConfirm(KINDS.getValue(name))
        }
        val push = hub.sentPushes().lastOrNull { it.payload.id == asked } ?: return
        active.confirms.openNotified(
            PushConfirmRef(origin, push.payload.id, push.device, push.payload.cap.orEmpty(), push.payload.module, null),
        )
    }

    private suspend fun signedIn(model: AppModel): ActiveHub? {
        repeat(START_TRIES) {
            model.active?.takeIf { it.state == HubState.Ready && it.me != null }?.let { return it }
            delay(START_STEP_MS)
        }
        return null
    }

    /** Another key than the one that will ask, trusted three days ago. */
    private fun trustStranger(origin: HubOrigin, receiver: String, name: String) = phone.receivers.save(
        ReceiverPin(origin, MODULE, receiver, FakeHub.STRANGER_IDENTITY, name, Instant.now() - Duration.ofDays(3)),
    )

    companion object {
        private const val TAG = "DebugLaunch"
        private const val MODULE = "school"
        private const val START_TRIES = 200
        private const val START_STEP_MS = 50L

        private val KINDS = mapOf(
            "login" to FakeConfirmKind.LOGIN,
            "changed" to FakeConfirmKind.LOGIN,
            "twin" to FakeConfirmKind.LOGIN,
            "show" to FakeConfirmKind.SHOW,
            "plain" to FakeConfirmKind.PLAIN,
            "mismatch" to FakeConfirmKind.MISMATCH,
            "forged" to FakeConfirmKind.FORGED,
            "signup" to FakeConfirmKind.SIGNUP,
            "signup-rules" to FakeConfirmKind.SIGNUP_RULES,
        )

        /** The kinds that need this phone's keys. */
        val NAMES: Set<String> = KINDS.keys + setOf("pair", "pair-mismatch", "pair-scan", "pair-twin")
    }
}

/** Device keys in memory, for the fake launch alone: its prompt says yes at once. */
private class DebugDeviceKeys : DeviceKeyProvider {
    private class Keys(val sign: KeyPair, val agree: KeyPair, val bundle: KeyPair)

    private val kept: MutableMap<String, Keys> = ConcurrentHashMap()

    override fun make(deviceId: String, origin: HubOrigin, now: Instant): DeviceKeyRecord {
        val keys = Keys(pair(), pair(), pair())
        kept[deviceId] = keys
        return DeviceKeyRecord(deviceId, origin, deviceId, keys.sign.point(), keys.agree.point(), keys.bundle.point(), now)
    }

    override suspend fun unlock(record: DeviceKeyRecord, reason: String): UnlockedDeviceKeys {
        val sign = keys(record).sign
        val opener = unlockOpener(record, reason)
        return UnlockedDeviceKeys(
            record.signPublic, record.agreePublic, record.bundlePublic, signer = { sign(sign, it) },
            opener = { bundle, binding -> opener.open(bundle, binding) },
        )
    }

    override suspend fun unlockOpener(record: DeviceKeyRecord, reason: String): DeviceBundleOpener {
        val agree = AgreementKey(record.agreePublic, keys(record).agree.private)
        return DeviceBundleOpener { bundle, binding -> bundle.open(agree, record.bundlePublic, binding) }
    }

    override fun signBundle(record: DeviceKeyRecord, message: ByteArray): ByteArray = sign(keys(record).bundle, message)

    override fun isLost(record: DeviceKeyRecord): Boolean = record.alias !in kept

    override fun delete(record: DeviceKeyRecord) {
        kept -= record.alias
    }

    private fun keys(record: DeviceKeyRecord): Keys = kept[record.alias] ?: throw DeviceKeyException(DeviceKeyError.INVALIDATED)

    private fun pair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }

    private fun KeyPair.point(): ByteArray = ConfirmFormat.x963(public as ECPublicKey)

    private fun sign(pair: KeyPair, message: ByteArray): ByteArray = ConfirmFormat.signatureFromDer(
        Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(message); sign() },
    )
}
