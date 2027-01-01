package familyhub.vectors.confirm

import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceBundle
import familyhub.hubkit.confirm.SealedPrefill
import familyhub.hubkit.confirm.SealedPrefill.Outcome
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormBundle
import familyhub.hubkit.tabs.FormDevice
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.ModuleForm
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Go's vector of the sealed prefill (fh:docs/snippets/prefill-vector.json): every case gives the same outcome here (A2 to
// A5 before the prompt, then the opening and C2 to C4), whether the phone would ask for the prompt, and the values it fills.
// Ported from ios/HubKit/Tests/HubKitTests/Confirm/SealedPrefillVectorTests.swift (family-hub v1.23.0).
class SealedPrefillVectorTest {
    private val v = ConfirmVectorFiles.json("prefill-vector.json")
    private val phone = v.obj("phone")

    // The keys are those of confirm-vector.json, which knows how to use them.
    private val keys = ConfirmVector()

    @Test
    fun theKeysAreThoseOfTheConfirmations() {
        assertTrue(File("SOURCES.md").readLines().any { it.startsWith("| `confirm/prefill-vector.json` |") })
        assertEquals(ConfirmFormat.encode(keys.public("device_agree")), phone.obj("agree").text("public"))
        assertEquals(ConfirmFormat.encode(keys.public("device_bundle")), phone.text("bundle_public"))
    }

    @Test
    fun everyCaseHasGosOutcome() {
        val cases = v.objects("cases")
        assertEquals(37, cases.size)
        for (c in cases) {
            val name = c.text("name")
            val form = ModuleForm(
                "edit", LocalizedText(mapOf("en" to "Edit")),
                fields = c.obj("form").objects("fields").map(::field),
                device = FormDevice((c["agree"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).content }),
            )
            val bundle = FormBundle(c.obj("bundle").text("form"), c.obj("bundle").text("value"))
            val binding = BundleBinding(v.text("hub"), v.text("module"), v.text("account"), v.text("person"), bundle.form)
            val bundleKey = ConfirmFormat.decodeKey(phone.text("bundle_public"))
            val before = SealedPrefill.preflight(form, bundle, phone.obj("agree").text("kid"), bundleKey, binding)
            assertEquals("$name: the prompt", (c.getValue("face_id") as JsonPrimitive).boolean, before == null)

            var filled: Map<String, String>? = null
            val outcome = before ?: try {
                val opened = DeviceBundle.parse(bundle.value).open(keys.agreement("device_agree"), bundleKey, binding)
                val values = (c["values"] as? JsonObject)?.texts().orEmpty()
                when (val result = SealedPrefill.fill(form, values, opened)) {
                    is SealedPrefill.Result.Filled -> Outcome.FILL.also { filled = result.values }
                    is SealedPrefill.Result.Refused -> result.outcome
                }
            } catch (_: ConfirmException) {
                Outcome.FAIL // C1
            }
            assertEquals(name, c.text("outcome"), outcome.wire)
            assertEquals(name, (c["fill"] as? JsonObject)?.texts(), filled)
        }
    }

    private fun field(o: JsonObject) = FormField(
        key = o.text("key"),
        label = LocalizedText(o.obj("label").texts()),
        type = SetupFieldType.fromWire(o.text("type")),
        autocomplete = o.textOrNull("autocomplete"),
        seal = o.textOrNull("seal"),
        pins = o.textOrNull("pins"),
    )
}
