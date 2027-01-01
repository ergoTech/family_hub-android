package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import kotlinx.coroutines.CompletableDeferred
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.UUID

/**
 * Device keys in memory for the tests, in place of the Android Keystore's (`SoftwareDeviceKeyProvider` in
 * `fh:ios/HubKit/Sources/HubKit/Confirm/DeviceKeys.swift`). The prompt answers at once, or fails with [failure].
 */
class SoftwareDeviceKeys : DeviceKeyProvider {
    private class Keys(val sign: KeyPair, val agree: KeyPair, val bundle: KeyPair)

    private val kept = HashMap<String, Keys>()

    /** What the next prompts end in, if anything. */
    @Volatile var failure: DeviceKeyError? = null

    /** Set: a prompt waits until it is completed, as a person who has not answered yet. */
    @Volatile var hold: CompletableDeferred<Unit>? = null

    /** The titles of the prompts that also authorize a signature, in order. */
    val unlocks = mutableListOf<String>()

    /** The titles of the prompts for the key agreement key alone. */
    val openers = mutableListOf<String>()

    /** The aliases whose keys were invalidated, as a new fingerprint does. */
    val lost = mutableSetOf<String>()

    /** How many records' private keys are kept. */
    val count: Int get() = kept.size

    /** The aliases of the kept keys. */
    fun aliases(): Set<String> = kept.keys.toSet()

    override fun make(deviceId: String, origin: HubOrigin, now: Instant): DeviceKeyRecord {
        val alias = "software." + UUID.randomUUID()
        val keys = Keys(pair(), pair(), pair())
        kept[alias] = keys
        return DeviceKeyRecord(deviceId, origin, alias, keys.sign.point(), keys.agree.point(), keys.bundle.point(), now)
    }

    override suspend fun unlock(record: DeviceKeyRecord, reason: String): UnlockedDeviceKeys {
        val keys = keys(record)
        unlocks += reason
        hold?.await()
        failure?.let { throw DeviceKeyException(it) }
        return UnlockedDeviceKeys(
            record.signPublic, record.agreePublic, record.bundlePublic,
            signer = { sign(keys.sign, it) },
            opener = { bundle, binding -> bundle.open(AgreementKey(record.agreePublic, keys.agree.private), record.bundlePublic, binding) },
        )
    }

    override suspend fun unlockOpener(record: DeviceKeyRecord, reason: String): DeviceBundleOpener {
        val keys = keys(record)
        openers += reason
        hold?.await()
        failure?.let { throw DeviceKeyException(it) }
        return DeviceBundleOpener { bundle, binding ->
            bundle.open(AgreementKey(record.agreePublic, keys.agree.private), record.bundlePublic, binding)
        }
    }

    override fun signBundle(record: DeviceKeyRecord, message: ByteArray): ByteArray = sign(keys(record).bundle, message)

    override fun isLost(record: DeviceKeyRecord): Boolean = record.alias in lost || record.alias !in kept

    override fun delete(record: DeviceKeyRecord) {
        kept -= record.alias
    }

    private fun keys(record: DeviceKeyRecord): Keys =
        kept[record.alias]?.takeIf { record.alias !in lost } ?: throw DeviceKeyException(DeviceKeyError.INVALIDATED)

    private fun pair(): KeyPair =
        KeyPairGenerator.getInstance("EC").run { initialize(ECGenParameterSpec("secp256r1")); generateKeyPair() }

    private fun KeyPair.point() = ConfirmFormat.x963(public as ECPublicKey)

    private fun sign(pair: KeyPair, message: ByteArray): ByteArray = ConfirmFormat.signatureFromDer(
        Signature.getInstance("SHA256withECDSA").run {
            initSign(pair.private)
            update(message)
            sign()
        },
    )
}

/** A bundle of the one value `password`, sealed to [record]'s key agreement key and signed with its bundle key. */
fun DeviceKeyProvider.sealedBundle(record: DeviceKeyRecord, binding: BundleBinding, password: String): String {
    val plain = ConfirmPlain.pad("""{"v":1,"values":{"password":"$password"}}""".encodeToByteArray(), DeviceBundle.PADDING)
    val ciphertext = Hpke.seal(record.agreePublic, DeviceBundle.info(binding, record.agreeKid), plain)
    val signature = signBundle(record, DeviceBundle.statement(binding, record.agreeKid, ciphertext))
    return DeviceBundle.PREFIX + record.agreeKid + "." + ConfirmFormat.encode(ciphertext) + "." + ConfirmFormat.encode(signature)
}
