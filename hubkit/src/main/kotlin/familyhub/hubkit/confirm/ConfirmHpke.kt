package familyhub.hubkit.confirm

import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HpkePublicKey
import com.google.crypto.tink.hybrid.HybridConfig
import com.google.crypto.tink.util.Bytes
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.PrivateKey
import java.security.ProviderException
import java.security.interfaces.ECPublicKey
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// HPKE (RFC 9180, base mode) as confirmations use it (Go's `dsealed.go`): DHKEM(P-256, HKDF-SHA256), HKDF-SHA256 and
// AES-256-GCM, an empty AAD, one message per context. A ciphertext is enc (65 bytes) || AEAD output.
//
// Sealing is Tink's. Opening is this file's own: the phone's key agreement key lives in the Keystore (T8.3), which
// Tink's public HPKE API cannot use, so the one ECDH goes through KeyAgreement and the rest of the decapsulation is here.
//
// Ported from `seal` and `open` of ios/HubKit/Sources/HubKit/Confirm/ConfirmFormat.swift (family-hub v1.16.0), which
// are CryptoKit's HPKE.

/**
 * A P-256 key agreement private key to open with, and its public point ([publicKey], 65 bytes). [provider] names the
 * JCA provider that holds [privateKey] (`AndroidKeyStore` for a Keystore key); null lets the platform pick one.
 */
class AgreementKey(val publicKey: ByteArray, private val privateKey: PrivateKey, private val provider: String? = null) {
    /** One ECDH with [peer]: the x coordinate of the shared point, 32 bytes. */
    internal fun sharedSecret(peer: ECPublicKey): ByteArray {
        val agreement = if (provider == null) {
            KeyAgreement.getInstance("ECDH")
        } else {
            KeyAgreement.getInstance("ECDH", provider)
        }
        agreement.init(privateKey)
        agreement.doPhase(peer, true)
        return agreement.generateSecret()
    }
}

internal object Hpke {
    private const val KEM_ID = 0x0010
    private const val KDF_ID = 0x0001
    private const val AEAD_ID = 0x0002
    private const val MODE_BASE: Byte = 0

    /** Nsecret, Nk, Nn and the length of a P-256 shared secret. */
    private const val SECRET_LENGTH = 32
    private const val KEY_LENGTH = 32
    private const val NONCE_LENGTH = 12

    private val VERSION = "HPKE-v1".encodeToByteArray()
    private val KEM_SUITE = "KEM".encodeToByteArray() + i2osp(KEM_ID)
    private val HPKE_SUITE = "HPKE".encodeToByteArray() + i2osp(KEM_ID) + i2osp(KDF_ID) + i2osp(AEAD_ID)

    private val parameters: HpkeParameters by lazy {
        HybridConfig.register()
        HpkeParameters.builder()
            .setKemId(HpkeParameters.KemId.DHKEM_P256_HKDF_SHA256)
            .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
            .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
            .setVariant(HpkeParameters.Variant.NO_PREFIX)
            .build()
    }

    /**
     * Seals [plain] with [info] to the key agreement key [key] (65 bytes); a key that is no P-256 point is
     * [ConfirmError.KEY], a failure of the sealing itself [ConfirmError.FORMAT], as in the Swift `seal`.
     */
    fun seal(key: ByteArray, info: ByteArray, plain: ByteArray): ByteArray {
        ConfirmFormat.publicKey(key)
        return try {
            val recipient = HpkePublicKey.create(parameters, Bytes.copyFrom(key), null)
            KeysetHandle.newBuilder()
                .addEntry(KeysetHandle.importKey(recipient).withRandomId().makePrimary())
                .build()
                .getPrimitive(RegistryConfiguration.get(), HybridEncrypt::class.java)
                .encrypt(plain, info)
        } catch (e: GeneralSecurityException) {
            throw ConfirmException(ConfirmError.FORMAT, e)
        }
    }

    /**
     * Opens [ciphertext] with [key] and [info]. Anything that does not open, a failure of the ECDH included, is
     * [ConfirmError.OPEN] with the platform's exception as its cause (a Keystore key that wants authentication, say).
     */
    fun open(key: AgreementKey, info: ByteArray, ciphertext: ByteArray): ByteArray {
        if (ciphertext.size < ConfirmFormat.ENC_LENGTH + ConfirmFormat.TAG_LENGTH) {
            throw ConfirmException(ConfirmError.OPEN)
        }
        val enc = ciphertext.copyOf(ConfirmFormat.ENC_LENGTH)
        return try {
            val shared = decapsulate(key, enc)
            try {
                decrypt(shared, info, ciphertext)
            } finally {
                shared.fill(0)
            }
        } catch (e: ConfirmException) {
            throw ConfirmException(ConfirmError.OPEN, e)
        } catch (e: GeneralSecurityException) {
            throw ConfirmException(ConfirmError.OPEN, e)
        } catch (e: ProviderException) {
            // The Keystore reports some failures of its own this way.
            throw ConfirmException(ConfirmError.OPEN, e)
        }
    }

    /** `Decap` of DHKEM (RFC 9180, 4.1): the KEM's shared secret. [enc] is checked to be a point of the curve. */
    private fun decapsulate(key: AgreementKey, enc: ByteArray): ByteArray {
        val dh = key.sharedSecret(ConfirmFormat.publicKey(enc))
        try {
            if (dh.size != SECRET_LENGTH) throw ConfirmException(ConfirmError.OPEN)
            val prk = labeledExtract(KEM_SUITE, ByteArray(0), "eae_prk", dh)
            return labeledExpand(KEM_SUITE, prk, "shared_secret", enc + key.publicKey, SECRET_LENGTH)
                .also { prk.fill(0) }
        } finally {
            dh.fill(0)
        }
    }

    /** The key schedule of base mode (RFC 9180, 5.1) and the context's first message. */
    private fun decrypt(shared: ByteArray, info: ByteArray, ciphertext: ByteArray): ByteArray {
        val none = ByteArray(0)
        val context = byteArrayOf(MODE_BASE) +
            labeledExtract(HPKE_SUITE, none, "psk_id_hash", none) +
            labeledExtract(HPKE_SUITE, none, "info_hash", info)
        val secret = labeledExtract(HPKE_SUITE, shared, "secret", none)
        val key = labeledExpand(HPKE_SUITE, secret, "key", context, KEY_LENGTH)
        val nonce = labeledExpand(HPKE_SUITE, secret, "base_nonce", context, NONCE_LENGTH)
        secret.fill(0)
        try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val tag = GCMParameterSpec(ConfirmFormat.TAG_LENGTH * 8, nonce)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), tag)
            return cipher.doFinal(ciphertext, ConfirmFormat.ENC_LENGTH, ciphertext.size - ConfirmFormat.ENC_LENGTH)
        } finally {
            key.fill(0)
        }
    }

    private fun labeledExtract(suite: ByteArray, salt: ByteArray, label: String, ikm: ByteArray): ByteArray {
        // An empty HMAC key is HKDF's "salt of HashLen zeros"; SecretKeySpec refuses an empty one.
        val key = if (salt.isEmpty()) ByteArray(SECRET_LENGTH) else salt
        val message = VERSION + suite + label.encodeToByteArray() + ikm
        return hmac(key, message).also { message.fill(0) }
    }

    /** HKDF-Expand for [length] of at most one hash, which is all this suite asks for. */
    private fun labeledExpand(suite: ByteArray, prk: ByteArray, label: String, info: ByteArray, length: Int): ByteArray {
        val block = hmac(prk, i2osp(length) + VERSION + suite + label.encodeToByteArray() + info + byteArrayOf(1))
        return block.copyOf(length).also { block.fill(0) }
    }

    private fun hmac(key: ByteArray, message: ByteArray): ByteArray = Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key, "HmacSHA256"))
        doFinal(message)
    }

    private fun i2osp(value: Int): ByteArray = ByteBuffer.allocate(2).putShort(value.toShort()).array()
}
