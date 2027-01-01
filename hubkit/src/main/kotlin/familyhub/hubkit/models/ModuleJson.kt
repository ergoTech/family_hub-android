package familyhub.hubkit.models

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Reads and writes the models of `account/modules/{id}/...` by the rules of the Swift `Codable` models
 * (`fh:ios/HubKit/Sources/HubKit/Models/ModuleModels.swift`, family-hub v1.11.0), for the reasons [AccountJson] gives:
 * a list Go may send as `null` reads as empty, a type of a newer contract is [SetupFieldType.Other], a required key
 * that is missing, `null` or of another type is an error.
 */
internal object ModuleJson {
    /** A text per language, or one plain string. */
    fun localizedText(e: JsonElement): LocalizedText {
        if (e is JsonPrimitive) return LocalizedText.plain(e.str())
        return LocalizedText(e.obj().mapValues { it.value.str() })
    }

    /** [localizedText] written back: one plain string as a string, a text per language as an object. */
    fun writeLocalizedText(t: LocalizedText): JsonElement =
        if (t.values.keys == setOf("")) JsonPrimitive(t.values.getValue("")) else JsonObject(t.values.mapValues { JsonPrimitive(it.value) })

    /** [setupStep] written back. */
    fun writeSetupStep(s: SetupStep): JsonObject = JsonObject(
        buildMap {
            put("id", JsonPrimitive(s.id))
            s.note?.let { put("note", writeLocalizedText(it)) }
        },
    )

    fun setupStep(e: JsonElement): SetupStep {
        val o = e.obj()
        return SetupStep(id = o.string("id"), note = o.optional("note")?.let(::localizedText))
    }

    fun setupField(e: JsonElement): SetupField {
        val o = e.obj()
        return SetupField(
            key = o.string("key"),
            label = localizedText(o.required("label")),
            type = SetupFieldType.fromWire(o.string("type")),
            required = o.required("required").bool(),
            set = o.required("set").bool(),
            step = o.optional("step")?.str(),
            autocomplete = o.optional("autocomplete")?.str(),
            seal = o.optional("seal")?.str(),
            // As in Swift: a help line that does not decode is no help line, the field stays.
            help = o.optional("help")?.let { runCatching { localizedText(it) }.getOrNull() },
        )
    }

    fun sealKey(e: JsonElement): SealKey {
        val o = e.obj()
        return SealKey(kid = o.string("kid"), alg = o.string("alg"), spki = o.string("spki"))
    }

    /** Who may use a module: an unknown mode is an error (the account's own read turns it into none). */
    fun access(e: JsonElement): ModuleAccess {
        val o = e.obj()
        val mode = when (o.string("mode")) {
            "all" -> ModuleAccess.Mode.All
            "selected" -> ModuleAccess.Mode.Selected
            else -> throw SerializationException("an unknown access mode")
        }
        val people = o.optional("people")?.arr()?.map { it.str() } ?: emptyList()
        // Swift keeps the people only for `selected`.
        return if (mode == ModuleAccess.Mode.Selected) ModuleAccess.selected(people) else ModuleAccess.All
    }

    /** The body of `PUT .../access`: `people` only for `selected`. */
    fun accessBody(access: ModuleAccess): JsonObject = JsonObject(
        buildMap {
            put("mode", JsonPrimitive(access.mode.wire))
            if (access.mode == ModuleAccess.Mode.Selected) put("people", JsonArray(access.people.map(::JsonPrimitive)))
        },
    )

    /** The body of `PUT .../setup`: every key's value under `values`. */
    fun setupBody(values: Map<String, String>): JsonObject =
        JsonObject(mapOf("values" to JsonObject(values.mapValues { JsonPrimitive(it.value) })))
}

/** `GET` and `PUT /api/account/modules/{id}/setup`. */
internal object SetupStateJson : WireStrategy<SetupState>("familyhub.SetupState") {
    override fun read(root: JsonElement): SetupState {
        val o = root.obj()
        return SetupState(
            fields = o.list("fields", ModuleJson::setupField),
            configured = o.required("configured").bool(),
            error = o.optional("error")?.str(),
            step = o.optional("step")?.str(),
            key = o.optional("key")?.let(ModuleJson::sealKey),
            note = o.optional("note")?.let(ModuleJson::localizedText),
            errorText = o.optional("error_text")?.let(ModuleJson::localizedText),
            // As in Swift: codes this app cannot read are none, and a value that is not a code is left out (the hub
            // checks them too); the step shows its fields without them.
            codes = orNull { o.optional("codes")?.obj()?.mapValues { it.value.str() } }.orEmpty().filterValues(SetupCode::isValid),
        )
    }
}

/** `GET /api/account/modules/{id}/status`. */
internal object ModuleStatusJson : WireStrategy<ModuleStatus>("familyhub.ModuleStatus") {
    override fun read(root: JsonElement): ModuleStatus {
        val o = root.obj()
        return ModuleStatus(
            configured = o.required("configured").bool(),
            healthy = o.required("healthy").bool(),
            detail = o.optional("detail")?.str(),
        )
    }
}

/** The answer of `PUT /api/account/modules/{id}/access`: what the hub stored. */
internal object ModuleAccessJson : WireStrategy<ModuleAccess>("familyhub.ModuleAccess") {
    override fun read(root: JsonElement): ModuleAccess = ModuleJson.access(root)
}

/** `GET /api/account/icons`: module id → hash; `null` (Go's empty map) is no icons. */
internal object IconHashesJson : WireStrategy<Map<String, String>>("familyhub.IconHashes") {
    override fun read(root: JsonElement): Map<String, String> =
        if (root is JsonNull) emptyMap() else root.obj().mapValues { it.value.str() }
}
