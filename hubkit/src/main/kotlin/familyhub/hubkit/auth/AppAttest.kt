package familyhub.hubkit.auth

import java.security.MessageDigest

/**
 * The app's proof at the app connect exchange (`gk:docs/NATIVE.md` v0.13.0, "Android Key Attestation"): the app proves to
 * the hub that it is a genuine copy of an allowed app, so that a hostile app on the same phone cannot exchange a code it
 * was never meant to hold. The counterpart of `fh:ios/HubKit/Sources/HubKit/Attest/AppAttest.swift` (family-hub v1.23.0),
 * with the Keystore in the place of Apple's service.
 *
 * The steps, as the app runs them, once the callback has given the code and only when discovery says
 * `android_key_attestation`:
 * 1. [clientDataHash]: what the attestation is bound to.
 * 2. [AppAttester.attest]: a new Keystore key with that hash as its attestation challenge, and the key's certificates.
 * 3. [KeyAttestation], sent with `HubApi.exchangeAppConnect`.
 */
object AppAttest {
    /** The context line of the bound data, the same for Apple's attestation and Android's. */
    const val CONTEXT = "mcp-gatekeeper-app-connect-v1"

    /**
     * `SHA-256(context \n public_url \n code \n verifier)`, 32 bytes: the key's attestation challenge.
     *
     * @param publicUrl the hub's origin exactly as discovery's `gatekeeper.public_url` writes it.
     * @param code the exchange's one-time code.
     * @param verifier the exchange's PKCE verifier.
     */
    fun clientDataHash(publicUrl: String, code: String, verifier: String): ByteArray =
        MessageDigest.getInstance("SHA-256").digest("$CONTEXT\n$publicUrl\n$code\n$verifier".encodeToByteArray())
}

/** An Android Key Attestation: the certificate chain of a key made for one exchange. */
class KeyAttestation(
    /** The certificates in DER as `KeyStore.getCertificateChain` answers them: the key's own first, the root last. */
    val chain: List<ByteArray>,
) {
    /** `certificate_chain` as the exchange's body writes it: base64url without padding, in the same order. */
    val wireChain: List<String> get() = chain.map(WebAuthnWire::base64Url)

    override fun toString(): String = "KeyAttestation(${chain.size} certificates)"

    companion object {
        /** `attestation_format` of this proof. */
        const val FORMAT = "android-key"
    }
}

/** Why the app could not be attested. */
enum class AppAttestError {
    /** This device cannot attest: trying again changes nothing. */
    UNSUPPORTED,

    /** The system has no attestation to give now, such as no network to fetch its keys with: trying again may work. */
    FAILED,
}

/** Thrown by [AppAttester.attest]. */
class AppAttestException(val error: AppAttestError, cause: Throwable? = null) : Exception(error.name, cause)

/**
 * The system's key attestation as the app uses it: `KeystoreAppAttester` of `:hubkit-android` is the real one, and
 * `FakeAppAttester` of `:fakehub` serves the tests and the fake hub. Both calls block on the Keystore.
 */
interface AppAttester {
    /**
     * Whether this device can attest at all, asked before the person is sent to the hub's page. True does not promise that
     * a hub accepts the proof: only the hub reads what the hardware says about the phone's boot.
     */
    fun isSupported(): Boolean

    /**
     * A new key attested over [clientDataHash] ([AppAttest.clientDataHash]) for one exchange. The key is gone when this
     * returns or throws: only its certificates are of use, and once.
     *
     * @throws AppAttestException when there is no attestation.
     */
    fun attest(clientDataHash: ByteArray): KeyAttestation

    /** A device that cannot attest. */
    object None : AppAttester {
        override fun isSupported(): Boolean = false

        override fun attest(clientDataHash: ByteArray): KeyAttestation = throw AppAttestException(AppAttestError.UNSUPPORTED)
    }
}
