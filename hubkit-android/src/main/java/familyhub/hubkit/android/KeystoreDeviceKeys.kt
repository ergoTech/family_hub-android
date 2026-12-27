package familyhub.hubkit.android

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.UserNotAuthenticatedException
import androidx.annotation.RequiresApi
import androidx.biometric.BiometricPrompt
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.confirm.AgreementKey
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.DeviceBundleOpener
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyProvider
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.UnlockedDeviceKeys
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.ProviderException
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.util.UUID

/**
 * The device keys of confirmations in the Android Keystore (PLAN 6.5; `fh:docs/PUSH.md`, "Android"): the counterpart of
 * `SecureEnclaveKeyProvider` in `fh:ios/HubKit/Sources/HubKit/Confirm/DeviceKeys.swift` (family-hub v1.22.0). In
 * StrongBox when the device has one that takes them, in the TEE otherwise.
 *
 * | Key | Purpose | Needs | A new fingerprint or face |
 * |---|---|---|---|
 * | `sign` | `PURPOSE_SIGN` | strong biometrics for each signature (`CryptoObject`) | invalidates it |
 * | `agree` | `PURPOSE_AGREE_KEY` (Android 12) | strong biometrics in the last [AGREE_SECONDS] seconds | invalidates it |
 * | `bundle` | `PURPOSE_SIGN` | nothing | leaves it |
 *
 * `agree` has a time window because a `CryptoObject` takes a `KeyAgreement` only from Android 16 QPR2. So the one prompt
 * of [unlock], which authorizes a signature of `sign`, opens `agree` too, while the prompt of [unlockOpener], which
 * carries no signature, leaves `sign` locked: the Keystore itself refuses it.
 *
 * @param softwareKeys whether keys the Keystore keeps in software will do: an emulator has no others. The contract wants
 *   hardware, so the release refuses them ([DeviceKeyError.UNSUPPORTED]), as iOS's has no software provider.
 */
@RequiresApi(Build.VERSION_CODES.S)
class KeystoreDeviceKeys(
    context: Context,
    private val prompt: OwnerPrompt,
    private val softwareKeys: Boolean,
) : DeviceKeyProvider {
    private val context = context.applicationContext

    override fun make(deviceId: String, origin: HubOrigin, now: Instant): DeviceKeyRecord {
        val alias = ALIAS_PREFIX + UUID.randomUUID()
        try {
            val record = DeviceKeyRecord(
                deviceId = deviceId,
                origin = origin,
                alias = alias,
                signPublic = generate(alias + SIGN, KeyProperties.PURPOSE_SIGN) {
                    setDigests(KeyProperties.DIGEST_SHA256)
                    needsBiometrics(seconds = 0)
                },
                agreePublic = generate(alias + AGREE, KeyProperties.PURPOSE_AGREE_KEY) {
                    needsBiometrics(AGREE_SECONDS)
                },
                bundlePublic = generate(alias + BUNDLE, KeyProperties.PURPOSE_SIGN) {
                    setDigests(KeyProperties.DIGEST_SHA256)
                    // As iOS's `WhenUnlocked`, where the Keystore and the lock screen agree on "unlocked".
                    setUnlockedDeviceRequired(KeystoreSessionKey.requiresUnlockedDevice(Build.VERSION.SDK_INT))
                },
                createdAt = now,
            )
            if (!softwareKeys && listOf(SIGN, AGREE, BUNDLE).any { isSoftware(alias + it) }) {
                throw DeviceKeyException(DeviceKeyError.UNSUPPORTED)
            }
            return record
        } catch (e: Exception) {
            deleteAliases(alias)
            throw e as? DeviceKeyException ?: DeviceKeyException(makeError(), e)
        }
    }

    private fun isSoftware(alias: String): Boolean {
        val info = KeyFactory.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE)
            .getKeySpec(privateKey(alias), KeyInfo::class.java)
        return info.securityLevel == KeyProperties.SECURITY_LEVEL_SOFTWARE
    }

    /** Why no key was made: the Keystore refuses one that needs biometrics when none are enrolled. */
    private fun makeError(): DeviceKeyError = DeviceKeySupport.availability(context) ?: DeviceKeyError.KEY_STORE

    private fun KeyGenParameterSpec.Builder.needsBiometrics(seconds: Int) {
        setUserAuthenticationRequired(true)
        setUserAuthenticationParameters(seconds, KeyProperties.AUTH_BIOMETRIC_STRONG)
        setInvalidatedByBiometricEnrollment(true)
    }

    private fun generate(alias: String, purpose: Int, more: KeyGenParameterSpec.Builder.() -> Unit): ByteArray {
        fun generate(strongBox: Boolean): ByteArray {
            val spec = KeyGenParameterSpec.Builder(alias, purpose)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .apply(more)
                .setIsStrongBoxBacked(strongBox)
                .build()
            val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).run {
                initialize(spec)
                generateKeyPair()
            }
            return ConfirmFormat.x963(pair.public as ECPublicKey)
        }
        if (context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)) {
            try {
                return generate(strongBox = true)
            } catch (_: ProviderException) {
                // `StrongBoxUnavailableException` among them: a StrongBox may lack key agreement. The TEE has it.
            }
        }
        return generate(strongBox = false)
    }

    override suspend fun unlock(record: DeviceKeyRecord, reason: String): UnlockedDeviceKeys {
        val signature = using { Signature.getInstance(SIGNATURE).apply { initSign(privateKey(record.alias + SIGN)) } }
        val agree = agreementKey(record)
        val signer = ask(reason, BiometricPrompt.CryptoObject(signature))?.signature ?: signature
        return UnlockedDeviceKeys(
            signPublic = record.signPublic,
            agreePublic = record.agreePublic,
            bundlePublic = record.bundlePublic,
            signer = { message -> using { signer.update(message); ConfirmFormat.signatureFromDer(signer.sign()) } },
            opener = { bundle, binding -> open(bundle, binding, agree, record) },
        )
    }

    override suspend fun unlockOpener(record: DeviceKeyRecord, reason: String): DeviceBundleOpener {
        // Before a prompt that could not help: `agree` itself never says it.
        if (isLost(record)) throw DeviceKeyException(DeviceKeyError.INVALIDATED)
        val agree = agreementKey(record)
        ask(reason, crypto = null)
        return DeviceBundleOpener { bundle, binding -> open(bundle, binding, agree, record) }
    }

    private suspend fun ask(reason: String, crypto: BiometricPrompt.CryptoObject?): BiometricPrompt.CryptoObject? = try {
        prompt.ask(reason, OwnerPrompt.Kind.BIOMETRIC, crypto)
    } catch (e: OwnerPromptException) {
        throw DeviceKeyException(DeviceKeySupport.error(e.error), e)
    }

    private fun agreementKey(record: DeviceKeyRecord): AgreementKey =
        using { AgreementKey(record.agreePublic, privateKey(record.alias + AGREE), KEYSTORE) }

    /** Opens a bundle; the key's own refusal (the window closed, the key gone) is not a bundle that does not open. */
    private fun open(bundle: DeviceBundle, binding: BundleBinding, agree: AgreementKey, record: DeviceKeyRecord): OpenedBundle = try {
        bundle.open(agree, record.bundlePublic, binding)
    } catch (e: ConfirmException) {
        throw keyRefusal(e)?.let { DeviceKeyException(it, e) } ?: e
    }

    override fun signBundle(record: DeviceKeyRecord, message: ByteArray): ByteArray = using {
        val signature = Signature.getInstance(SIGNATURE).apply {
            initSign(privateKey(record.alias + BUNDLE))
            update(message)
        }
        ConfirmFormat.signatureFromDer(signature.sign())
    }

    /**
     * Asks the Keystore to begin a signature: only a key that needs biometrics for each use says that it is invalidated
     * (checked on an emulator). `agree` answers "not authenticated" for good, as if the prompt were all it lacked; it was
     * made for the same enrolled biometrics, so what `sign` says holds for both.
     */
    override fun isLost(record: DeviceKeyRecord): Boolean {
        val signature = try {
            Signature.getInstance(SIGNATURE).apply { initSign(privateKey(record.alias + SIGN)) }
        } catch (e: DeviceKeyException) {
            return e.error == DeviceKeyError.INVALIDATED
        } catch (e: GeneralSecurityException) {
            return failure(e) == DeviceKeyError.INVALIDATED
        } catch (e: ProviderException) {
            return failure(e) == DeviceKeyError.INVALIDATED
        }
        try {
            // Refused without a prompt, which ends the operation: a begun one would stay open in the Keystore.
            signature.sign()
        } catch (_: GeneralSecurityException) {
        } catch (_: ProviderException) {
        }
        return false
    }

    override fun delete(record: DeviceKeyRecord) = deleteAliases(record.alias)

    private fun deleteAliases(alias: String) {
        for (key in listOf(SIGN, AGREE, BUNDLE)) {
            try {
                keyStore().deleteEntry(alias + key)
            } catch (_: GeneralSecurityException) {
                // Left behind: no record names it, so nothing uses it.
            } catch (_: IOException) {
            }
        }
    }

    // The Keystore

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    /** The private key under [alias]; one that is not there any more is [DeviceKeyError.INVALIDATED]. */
    private fun privateKey(alias: String): PrivateKey = keyStore().getKey(alias, null) as? PrivateKey
        ?: throw DeviceKeyException(DeviceKeyError.INVALIDATED)

    /** Runs [work] on a key; what the Keystore says is a [DeviceKeyException]. */
    private inline fun <T> using(work: () -> T): T = try {
        work()
    } catch (e: GeneralSecurityException) {
        throw DeviceKeyException(failure(e), e)
    } catch (e: ProviderException) {
        throw DeviceKeyException(failure(e), e)
    }

    /**
     * What a failure of the Keystore means. Only what is sure says that the keys are gone: the person would lose every
     * bundle sealed to them. Anything else may pass.
     */
    private fun failure(e: Throwable): DeviceKeyError = keyRefusal(e) ?: DeviceKeyError.FAILED

    /** The Keystore's refusal of the key itself in [e] or its causes; null when there is none. */
    private fun keyRefusal(e: Throwable): DeviceKeyError? {
        val chain = generateSequence(e) { it.cause }.take(8).toList()
        return when {
            chain.any { it is KeyPermanentlyInvalidatedException } -> DeviceKeyError.INVALIDATED
            chain.any { it is UserNotAuthenticatedException } -> DeviceKeyError.FAILED
            else -> null
        }
    }

    companion object {
        /** How long after the prompt the key agreement key opens a bundle. */
        const val AGREE_SECONDS = 5

        /** The prefix of the Keystore aliases; a random UUID and the key's own suffix follow. */
        internal const val ALIAS_PREFIX = "fh.device.v1."
        internal const val SIGN = ".sign"
        internal const val AGREE = ".agree"
        internal const val BUNDLE = ".bundle"

        private const val KEYSTORE = "AndroidKeyStore"
        private const val SIGNATURE = "SHA256withECDSA"
    }
}
