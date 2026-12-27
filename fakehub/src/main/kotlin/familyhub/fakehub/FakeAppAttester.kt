package familyhub.fakehub

import familyhub.hubkit.auth.AppAttestError
import familyhub.hubkit.auth.AppAttestException
import familyhub.hubkit.auth.AppAttester
import familyhub.hubkit.auth.KeyAttestation

/**
 * An [AppAttester] for tests, the demo and [FakeHub]: no Keystore (`FakeAppAttester` of
 * `fh:ios/HubKit/Sources/HubKit/Fakes/FakeAppAttester.swift`). Its "chain" is not certificates: the first entry is
 * [PREFIX] and the client data hash, which [FakeHub] checks as the real hub checks the attestation challenge.
 */
class FakeAppAttester(@Volatile var behavior: Behavior = Behavior.Attests) : AppAttester {
    enum class Behavior {
        Attests,

        /** The device cannot attest. */
        Unsupported,

        /** The device seems able to attest, and then no attestation comes, for good. */
        Refuses,

        /** The system has nothing to attest with now. */
        Fails,

        /** The chain is one the hub refuses, as a software key's or another app's is. */
        AttestsGarbage,
    }

    private val made = mutableListOf<ByteArray>()

    /** The client data hashes attested, in order. */
    val attested: List<ByteArray> get() = synchronized(made) { made.toList() }

    override fun isSupported(): Boolean = behavior != Behavior.Unsupported

    override fun attest(clientDataHash: ByteArray): KeyAttestation {
        when (behavior) {
            Behavior.Unsupported, Behavior.Refuses -> throw AppAttestException(AppAttestError.UNSUPPORTED)
            Behavior.Fails -> throw AppAttestException(AppAttestError.FAILED)
            Behavior.Attests, Behavior.AttestsGarbage -> Unit
        }
        synchronized(made) { made += clientDataHash }
        val leaf = if (behavior == Behavior.AttestsGarbage) "garbage".encodeToByteArray() else leaf(clientDataHash)
        return KeyAttestation(listOf(leaf, ROOT))
    }

    companion object {
        private val PREFIX = "fake-key-attestation-v1\n".encodeToByteArray()
        private val ROOT = "fake-root".encodeToByteArray()

        private fun leaf(clientDataHash: ByteArray) = PREFIX + clientDataHash

        /** Whether [attestation] is this attester's over [clientDataHash]. */
        internal fun accepts(attestation: KeyAttestation, clientDataHash: ByteArray): Boolean =
            attestation.chain.size == 2 && attestation.chain[0].contentEquals(leaf(clientDataHash)) &&
                attestation.chain[1].contentEquals(ROOT)
    }
}
