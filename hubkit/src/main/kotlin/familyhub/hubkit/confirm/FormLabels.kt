package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.required
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException

/**
 * The labels of a module's form fields as this phone last read the form: a confirmation names only a form and its fields'
 * keys, and with these its sheet shows "Website", not `site`. Kept per hub, module and form; labels only, never a value.
 *
 * Ported from ios/FamilyHub/Confirm/FormLabels.swift (family-hub v1.23.0): a file in place of UserDefaults.
 *
 * @param file where they outlive the process; null keeps them in memory. What cannot be read or written counts as none:
 *   the sheet then shows the key.
 */
class FormLabels(private val file: File? = null) {
    private class Entry(val origin: String, val module: String, val form: String, val labels: Map<String, String>) {
        fun isOf(origin: HubOrigin, module: String, form: String) =
            this.origin == origin.string && this.module == module && this.form == form
    }

    private var memory: List<Entry>? = null

    /** Keeps the [labels] (field key → label in the app's language) of a form just read, the empty ones left out. */
    @Synchronized
    fun keep(labels: Map<String, String>, origin: HubOrigin, module: String, form: String) {
        val named = labels.filterValues { it.isNotEmpty() }
        if (labels(origin, module, form) == named) return
        val others = load().filterNot { it.isOf(origin, module, form) }
        store(if (named.isEmpty()) others else (others + Entry(origin.string, module, form, named)).takeLast(MAX_FORMS))
    }

    /** The labels of a form's fields; empty when this phone has not read it. */
    @Synchronized
    fun labels(origin: HubOrigin, module: String, form: String): Map<String, String> =
        load().firstOrNull { it.isOf(origin, module, form) }?.labels.orEmpty()

    /** Forgets every form of a hub (signing out of it, removing it). */
    @Synchronized
    fun deleteAll(origin: HubOrigin) = store(load().filterNot { it.origin == origin.string })

    private fun load(): List<Entry> = memory ?: read().also { memory = it }

    private fun read(): List<Entry> = try {
        if (file?.exists() == true) HubJson.parse(file.readBytes()).obj().list("forms", ::entry) else emptyList()
    } catch (_: IOException) {
        emptyList()
    } catch (_: SerializationException) {
        emptyList()
    }

    private fun entry(json: JsonElement): Entry {
        val o = json.obj()
        val labels = o.required("labels").obj().mapValues { it.value.str() }
        return Entry(o.string("origin"), o.string("module"), o.string("form"), labels)
    }

    private fun store(entries: List<Entry>) {
        memory = entries
        if (file == null) return
        try {
            if (entries.isEmpty()) {
                file.delete()
                return
            }
            val list = entries.map { e ->
                JsonObject(
                    mapOf(
                        "origin" to JsonPrimitive(e.origin),
                        "module" to JsonPrimitive(e.module),
                        "form" to JsonPrimitive(e.form),
                        "labels" to JsonObject(e.labels.mapValues { JsonPrimitive(it.value) }),
                    ),
                )
            }
            replaceFile(file, JsonObject(mapOf("forms" to JsonArray(list))).toString().encodeToByteArray())
        } catch (_: IOException) {
            // Kept for this process only.
        }
    }

    private companion object {
        /** The forms read last. */
        const val MAX_FORMS = 100
    }
}
