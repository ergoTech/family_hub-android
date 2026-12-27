package familyhub.hubkit.android

import android.os.Build
import android.security.KeyStoreException
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import androidx.annotation.RequiresApi
import familyhub.hubkit.auth.AppAttestError
import familyhub.hubkit.auth.AppAttestException
import familyhub.hubkit.auth.AppAttester
import familyhub.hubkit.auth.KeyAttestation
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec

/**
 * Android Key Attestation of this app for one app connect exchange (`gk:docs/NATIVE.md` v0.13.0, "Android Key
 * Attestation"): a P-256 key in the Android Keystore, made with the exchange's hash as its attestation challenge, whose
 * certificate chain the phone's secure hardware signs. Nothing is ever signed with the key, so it is in the TEE and not
 * in StrongBox, which is slower and which the hub does not ask for.
 *
 * The key lives only while [attest] runs: its entry is deleted before the chain is handed out, on a failure too, and one
 * left by a process that ended in the middle goes with the next call.
 *
 * @param softwareKeys only for a debug build: also tries where the Keystore has no secure hardware (an emulator), so
 *   that a hub's refusal can be seen there. No hub accepts such a proof.
 * @param alias differs only in the tests on a device.
 */
class KeystoreAppAttester(
    private val softwareKeys: Boolean = false,
    private val alias: String = ALIAS,
) : AppAttester {
    /** Makes a key without an attestation and asks where it is kept: below Android 12 no feature flag tells it. */
    override fun isSupported(): Boolean = softwareKeys || synchronized(LOCK) {
        try {
            generate(challenge = null)
            val key = keyStore().getKey(alias, null) as? PrivateKey ?: return@synchronized false
            isInSecureHardware(KeyFactory.getInstance(key.algorithm, KEYSTORE).getKeySpec(key, KeyInfo::class.java))
        } catch (_: Exception) {
            false
        } finally {
            deleteKey()
        }
    }

    override fun attest(clientDataHash: ByteArray): KeyAttestation = synchronized(LOCK) {
        try {
            generate(challenge = clientDataHash)
            val chain = keyStore().getCertificateChain(alias).orEmpty().map { it.encoded }
            // A key the system could not attest has its own self-signed certificate alone.
            if (chain.size < 2) throw AppAttestException(AppAttestError.UNSUPPORTED)
            KeyAttestation(chain)
        } catch (e: AppAttestException) {
            throw e
        } catch (e: Exception) {
            throw AppAttestException(if (mayWorkLater(e)) AppAttestError.FAILED else AppAttestError.UNSUPPORTED, e)
        } finally {
            deleteKey()
        }
    }

    private fun generate(challenge: ByteArray?) {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .setAttestationChallenge(challenge)
            .build()
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE).run {
            initialize(spec)
            generateKeyPair()
        }
    }

    private fun isInSecureHardware(info: KeyInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
        } else {
            @Suppress("DEPRECATION")
            info.isInsideSecureHardware
        }

    /**
     * Whether the Keystore says that trying again soon may help: a phone fetches its attestation keys from Google, and may
     * have none left while it is offline. Android tells it from version 13 on; before that every failure counts as final,
     * and the person connects with a link.
     */
    private fun mayWorkLater(e: Throwable): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            generateSequence(e) { it.cause }.take(MAX_CAUSES).filterIsInstance<KeyStoreException>().any(::mayWorkLater)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun mayWorkLater(e: KeyStoreException): Boolean = when (e.retryPolicy) {
        KeyStoreException.RETRY_WITH_EXPONENTIAL_BACKOFF, KeyStoreException.RETRY_WHEN_CONNECTIVITY_AVAILABLE -> true
        else -> false
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun deleteKey() {
        try {
            keyStore().deleteEntry(alias)
        } catch (_: GeneralSecurityException) {
            // Left behind: the next key takes its alias, and is deleted in turn.
        } catch (_: IOException) {
        }
    }

    companion object {
        /** The one alias: a new key replaces what is under it. */
        const val ALIAS = "fh.appconnect.v1"

        private const val KEYSTORE = "AndroidKeyStore"
        private const val MAX_CAUSES = 8

        /** One key at a time under [ALIAS], whichever attester makes it. */
        private val LOCK = Any()
    }
}
