package familyhub.vectors.sealed

import familyhub.hubkit.sealed.SealKey
import familyhub.hubkit.sealed.SealTarget
import familyhub.hubkit.sealed.Sealed
import familyhub.hubkit.sealed.contractLabel
import familyhub.hubkit.sealed.openSealed
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

// The cross-implementation vectors, sealed to the TEST-ONLY key: the WebCrypto one (fh:pkg/contract/sealed/testdata/
// webcrypto-vector.json, the browser's calls) opens here, and the Kotlin one, made by HubKit's own seal, is what Go's
// TestSwiftVector opens in place of swift-vector.json. To make the Kotlin vector again, from the repository's root:
//
//     ./gradlew :vectors:test --tests 'familyhub.vectors.sealed.SealedVectorTest.writeTheKotlinVector' \
//         -PkotlinVectorOut=vectors/sealed/kotlin-vector.json
//
// Ported from ios/HubKit/Tests/HubKitTests/Sealed/SealedVectorTests.swift (family-hub v1.11.0).
class SealedVectorTest {
    companion object {
        val kotlinTarget = SealTarget(module = "school", account = "acc_kotlin", person = "per_kotlin", field = "pin")
        const val KOTLIN_PLAINTEXT = "sealed in Kotlin: zażółć gęślą jaźń ✓ 🔑"
    }

    private val key = TestKey.load()
    private val sealKey = SealKey(key.kid, Sealed.ALG, key.spki)

    private fun Vector.target() = SealTarget(module, account, person, field)

    private fun open(value: String, target: SealTarget) =
        openSealed(value, contractLabel(target, key.kid), key.kid, key.privateKey)

    @Test
    fun opensTheWebCryptoVector() {
        val vector = Vector.load("webcrypto-vector.json")
        assertEquals(key.kid, vector.kid)
        assertEquals(vector.plaintext, open(vector.value, vector.target()))
        assertThrows("the label binds the field", Exception::class.java) {
            open(vector.value, vector.target().copy(field = "code"))
        }
        assertThrows("and the person", Exception::class.java) {
            open(vector.value, vector.target().copy(person = "per_other"))
        }
    }

    @Test
    fun sealsToTheTestKeyForTheWebCryptoVectorsBinding() {
        val vector = Vector.load("webcrypto-vector.json")
        val value = Sealed.seal(vector.plaintext, sealKey, vector.target())
        assertTrue(value.startsWith("sealed.v1.${key.kid}."))
        assertEquals(vector.plaintext, open(value, vector.target()))
    }

    @Test
    fun opensTheCommittedKotlinVector() {
        val vector = Vector.load("kotlin-vector.json")
        assertEquals(key.kid, vector.kid)
        assertEquals(kotlinTarget, vector.target())
        assertEquals(KOTLIN_PLAINTEXT, vector.plaintext)
        assertEquals(vector.plaintext, open(vector.value, vector.target()))
        // Go's TestSwiftVector checks that the label binds each of these; they must differ from the vector's own.
        for (other in listOf(
            vector.target().copy(module = "notes"),
            vector.target().copy(account = "acc_other"),
            vector.target().copy(person = "per_other"),
            vector.target().copy(field = "code"),
        )) {
            assertThrows("$other", Exception::class.java) { open(vector.value, other) }
        }
        assertEquals("written as JSON.stringify(vector, null, 2) writes it", vector.json(), VectorFiles.text("kotlin-vector.json"))
    }

    /** Runs only with -PkotlinVectorOut=<file>: seals a fresh Kotlin vector and writes it there. */
    @Test
    fun writeTheKotlinVector() {
        val out = System.getProperty("fh.kotlinVectorOut")
        assumeTrue("-PkotlinVectorOut is not set", !out.isNullOrEmpty())
        val value = Sealed.seal(KOTLIN_PLAINTEXT, sealKey, kotlinTarget)
        assertEquals(KOTLIN_PLAINTEXT, open(value, kotlinTarget))
        val vector = Vector(
            module = kotlinTarget.module, account = kotlinTarget.account, person = kotlinTarget.person,
            field = kotlinTarget.field, kid = key.kid, plaintext = KOTLIN_PLAINTEXT, value = value,
        )
        val file = File(out!!)
        file.parentFile?.mkdirs()
        file.writeText(vector.json(), Charsets.UTF_8)
    }
}
