package familyhub.vectors.sealed

import familyhub.hubkit.sealed.Oaep
import familyhub.hubkit.sealed.SealKey
import familyhub.hubkit.sealed.SealTarget
import familyhub.hubkit.sealed.Sealed
import familyhub.hubkit.sealed.SealedForm
import familyhub.hubkit.sealed.SealedKnownAnswerApi
import familyhub.hubkit.sealed.hex
import familyhub.hubkit.sealed.hexBytes
import familyhub.hubkit.sealed.openSealed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// HubKit's EME-OAEP encoding and sealing against Go's crypto/rsa, byte for byte: the known answers of
// oaep-known-answers.json (fh:ios/HubKit/Tests/HubKitTests/Sealed/Fixtures/, made by Go with fixed seeds, see
// fh:ios/HubKit/Tests/HubKitTests/Sealed/OAEPTests.swift) for the TEST-ONLY key.
// Ported from OAEPTests.encodesAndEncryptsByteForByteAsGoDoes (family-hub v1.11.0).
@OptIn(SealedKnownAnswerApi::class)
class OaepKnownAnswerTest {
    private class KnownAnswer(o: Map<String, Any?>) {
        val name = o.string("name")
        val module = o.string("module")
        val account = o.string("account")
        val person = o.string("person")
        val field = o.string("field")
        val kid = o.string("kid")
        val label = o.string("label")
        val message = o.string("message")
        val seed = o.string("seed")
        val em = o.string("em")
        val ciphertext = o.string("ciphertext")
        val value = o.string("value")
    }

    @Suppress("UNCHECKED_CAST")
    private val answers = (VectorFiles.json("oaep-known-answers.json")["answers"] as List<Map<String, Any?>>)
        .map(::KnownAnswer)

    @Test
    fun theAnswersCoverTheEdges() {
        assertEquals(4, answers.size)
        assertTrue("an empty message", answers.any { it.message.isEmpty() })
        assertTrue("the longest message", answers.any { Sealed.sealedBytes(it.message) == Sealed.MAX_SEALED_BYTES })
        assertTrue("a ciphertext with a leading zero byte", answers.any { it.ciphertext.startsWith("00") })
    }

    @Test
    fun encodesAndEncryptsByteForByteAsGoDoes() {
        val key = TestKey.load()
        val sealKey = SealKey(kid = key.kid, alg = Sealed.ALG, spki = key.spki)
        for (answer in answers) {
            val target = SealTarget(answer.module, answer.account, answer.person, answer.field)
            val seed = hexBytes(answer.seed)
            assertEquals(answer.name, key.kid, answer.kid)
            assertEquals("${answer.name}: the label", answer.label, Sealed.label(target, answer.kid))

            val em = Oaep.encode(answer.message.toByteArray(Charsets.UTF_8), answer.label.toByteArray(), seed, 384)
            assertEquals("${answer.name}: EM", answer.em, em.hex())

            val value = Sealed.seal(answer.message, sealKey, target, seed)
            assertEquals("${answer.name}: the sealed value", answer.value, value)
            assertEquals("${answer.name}: the ciphertext", answer.ciphertext, SealedForm.parse(value).ciphertext.hex())
            assertEquals("${answer.name}: it opens", answer.message, openSealed(value, answer.label, key.kid, key.privateKey))
        }
    }
}
