package familyhub.vectors.sealed

import familyhub.hubkit.sealed.SealKey
import familyhub.hubkit.sealed.SealTarget
import familyhub.hubkit.sealed.Sealed
import familyhub.hubkit.sealed.openSealed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Sealed fields of a module's form (docs/CONTRACT.md "Sealed fields"; pkg/contract/sealed FormLabel): their own label,
// checked against Go's vector sealed-form-vector.json (fh:docs/snippets/), sealed to the TEST-ONLY key.
// Ported from ios/HubKit/Tests/HubKitTests/Sealed/SealedFormVectorTests.swift (family-hub v1.11.0).
class SealedFormVectorTest {
    private val v = VectorFiles.json("sealed-form-vector.json")
    private val kid = v.string("kid")
    private val plaintext = v.string("plaintext")
    private val formLabel = v.string("form_label")
    private val setupLabel = v.string("setup_label")
    private val target = SealTarget(v.string("module"), v.string("account"), v.string("person"), v.string("field"), v.string("form"))

    @Suppress("UNCHECKED_CAST")
    private val mustNotOpenAs = (v["must_not_open_as"] as List<Map<String, Any?>>).map {
        SealTarget(it.string("module"), it.string("account"), it.string("person"), it.string("field"), it.string("form"))
    }

    private val key = TestKey.load()

    private fun open(value: String, label: String) = openSealed(value, label, key.kid, key.privateKey)

    @Test
    fun theLabelsAreGos() {
        assertEquals(formLabel, Sealed.label(target, kid))
        assertEquals("the setup label is unchanged", setupLabel, Sealed.label(target.copy(form = null), kid))
        assertNotEquals(formLabel, setupLabel)
    }

    @Test
    fun gosFormValueOpensUnderTheFormLabelOnly() {
        assertEquals(key.kid, kid)
        assertEquals(3, mustNotOpenAs.size)
        assertEquals(plaintext, open(v.string("value"), formLabel))
        assertThrows("a form value is not a setup value", Exception::class.java) { open(v.string("value"), setupLabel) }
        assertEquals(plaintext, open(v.string("setup_value"), setupLabel))
        assertThrows("a setup value never opens as the form field", Exception::class.java) {
            open(v.string("setup_value"), formLabel)
        }
        for (other in mustNotOpenAs) {
            assertThrows("$other", Exception::class.java) { open(v.string("value"), Sealed.label(other, kid)) }
        }
    }

    @Test
    fun whatTheAppSealsForAFormOpensForThatFormAndFieldOnly() {
        val value = Sealed.seal(plaintext, SealKey(key.kid, Sealed.ALG, key.spki), target)
        assertTrue(value.startsWith("sealed.v1.${key.kid}."))
        assertEquals(plaintext, open(value, formLabel))
        assertThrows(Exception::class.java) { open(value, setupLabel) }
        for (other in mustNotOpenAs) {
            assertThrows("$other", Exception::class.java) { open(value, Sealed.label(other, kid)) }
        }
    }
}
