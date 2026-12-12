package familyhub.hubkit.sealed

import java.security.MessageDigest

/**
 * Marks the parts of sealing that take the OAEP seed from the caller. A seed that is not fresh and random breaks the
 * encryption: only known-answer tests may use them, and they must opt in explicitly.
 */
@RequiresOptIn(
    message = "A fixed OAEP seed breaks the encryption: for known-answer tests only.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
annotation class SealedKnownAnswerApi

/**
 * The EME-OAEP encoding of RFC 8017 §7.1.1 (step 2) with SHA-256 as the hash and MGF1 with SHA-256 as the mask
 * generation function: what WebCrypto's RSA-OAEP with hash SHA-256 and Go's `rsa.EncryptOAEP(sha256.New(), …)` do
 * before the RSA primitive.
 *
 * Written out here because the platform's OAEP cannot be trusted to use MGF1-SHA-256: the transformation
 * `RSA/ECB/OAEPWithSHA-256AndMGF1Padding` takes MGF1-SHA-1 in AndroidKeyStore. Only raw RSA comes from the platform.
 *
 * Ported from `ios/HubKit/Sources/HubKit/Sealed/OAEP.swift` (family-hub v1.11.0).
 */
@SealedKnownAnswerApi
object Oaep {
    /** hLen: the length of a SHA-256 hash. */
    const val HASH_LENGTH = 32

    /**
     * Gives EM = 0x00 || maskedSeed || maskedDB, [k] bytes, for [message] under [label] with [seed]:
     *
     *     DB         = lHash || PS || 0x01 || M     lHash = SHA-256(label), PS = zeros, k − hLen − 1 bytes in all
     *     maskedDB   = DB ⊕ MGF1(seed, k − hLen − 1)
     *     maskedSeed = seed ⊕ MGF1(maskedDB, hLen)
     *
     * The caller checks the lengths: seed is hLen fresh random bytes, message at most k − 2·hLen − 2 bytes; anything
     * else is a programming error. EM unmasks to the message without any key, so it is as secret as the message: the
     * caller wipes it after use.
     */
    fun encode(message: ByteArray, label: ByteArray, seed: ByteArray, k: Int): ByteArray {
        require(seed.size == HASH_LENGTH) { "OAEP: the seed is not hLen bytes" }
        require(message.size <= k - 2 * HASH_LENGTH - 2) { "OAEP: the message is too long" }

        val db = ByteArray(k - HASH_LENGTH - 1)
        val maskedSeed = seed.copyOf()
        try {
            sha256().digest(label).copyInto(db)
            val messageStart = db.size - message.size
            db[messageStart - 1] = 0x01
            message.copyInto(db, messageStart)

            mgf1Xor(db, seed) // db is maskedDB from here on
            mgf1Xor(maskedSeed, db)

            val em = ByteArray(k)
            maskedSeed.copyInto(em, 1)
            db.copyInto(em, 1 + HASH_LENGTH)
            return em
        } finally {
            db.fill(0)
            maskedSeed.fill(0)
        }
    }

    /**
     * Xors MGF1 with SHA-256 (RFC 8017 §B.2.1) of [seed] into [out], `out.size` bytes of it: the hashes
     * SHA-256(seed || C) for the counter C = 0, 1, 2, … written as 4 big-endian bytes, one after another.
     */
    fun mgf1Xor(out: ByteArray, seed: ByteArray) {
        val digest = sha256()
        var done = 0
        var counter = 0
        while (done < out.size) {
            digest.update(seed)
            digest.update(
                byteArrayOf(
                    (counter ushr 24).toByte(),
                    (counter ushr 16).toByte(),
                    (counter ushr 8).toByte(),
                    counter.toByte(),
                ),
            )
            val hash = digest.digest()
            var i = 0
            while (i < hash.size && done < out.size) {
                out[done] = (out[done].toInt() xor hash[i].toInt()).toByte()
                done += 1
                i += 1
            }
            hash.fill(0)
            counter += 1
        }
    }

    private fun sha256(): MessageDigest = MessageDigest.getInstance("SHA-256")
}
