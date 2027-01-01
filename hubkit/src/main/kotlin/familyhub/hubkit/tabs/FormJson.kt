package familyhub.hubkit.tabs

import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.ModuleJson
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.WireStrategy
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.int
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.orNull
import familyhub.hubkit.models.required
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads a module's form by the rules of the Swift `Codable` models (`FormModels.swift`): a list Go may send as `null`
 * reads as empty, an empty optional text is none, a `help` this app cannot read is none, and a required key that is
 * missing or of another type is an error.
 */
internal object FormJson {
    private fun JsonObject.text(key: String): String? = optional(key)?.str()?.takeIf { it.isNotEmpty() }

    private fun JsonObject.localized(key: String): LocalizedText? = optional(key)?.let(ModuleJson::localizedText)

    fun form(e: JsonElement): ModuleForm {
        val o = e.obj()
        return ModuleForm(
            id = o.string("id"),
            title = o.localized("title") ?: LocalizedText(emptyMap()),
            description = o.localized("description"),
            submit = o.localized("submit"),
            fields = o.list("fields", ::field),
            key = o.optional("key")?.let(ModuleJson::sealKey),
            notice = o.text("notice"),
            device = o.optional("device")?.let { FormDevice(it.obj().list("agree") { kid -> kid.str() }) },
            // A bundle that does not read is no bundle: the form is drawn as without one.
            bundle = orNull { o.optional("bundle")?.obj()?.let { FormBundle(it.string("form"), it.string("value")) } },
        )
    }

    private fun field(e: JsonElement): FormField {
        val o = e.obj()
        return FormField(
            key = o.string("key"),
            label = o.localized("label") ?: LocalizedText(emptyMap()),
            type = SetupFieldType.fromWire(o.required("type").str()),
            required = o.optional("required")?.bool() ?: false,
            autocomplete = o.text("autocomplete"),
            value = o.optional("value")?.str(),
            seal = o.optional("seal")?.str(),
            scan = o.text("scan"),
            pins = o.text("pins"),
            options = o.list("options", ::option),
            help = orNull { o.localized("help") },
        )
    }

    private fun option(e: JsonElement): FormOption {
        val o = e.obj()
        return FormOption(
            id = o.string("id"),
            label = o.optional("label")?.str().orEmpty(),
            emoji = o.text("emoji"),
            initial = o.text("initial"),
            me = o.optional("me")?.bool() ?: false,
            color = orNull { o.optional("color")?.int() },
        )
    }

    fun requestBody(r: FormRequest): JsonObject = JsonObject(
        listOfNotNull(
            "values" to JsonObject(r.values.mapValues { JsonPrimitive(it.value) }),
            "section" to JsonPrimitive(r.opener.section),
            "row" to JsonPrimitive(r.opener.row),
            "action" to JsonPrimitive(r.opener.action),
            r.bundle?.takeIf { it.isNotEmpty() }?.let { "bundle" to JsonPrimitive(it) },
        ).toMap(),
    )
}

/** `GET /api/account/modules/{id}/forms/{form}`. */
internal object ModuleFormJson : WireStrategy<ModuleForm>("familyhub.ModuleForm") {
    override fun read(root: JsonElement): ModuleForm = FormJson.form(root)
}
