package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.string
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException

/** The remembered fields could not be read or written. */
class FormPinsException(cause: Throwable) : Exception("form pins", cause)

/**
 * The `pins: receiver` fields this phone has seen, per hub, module and form (docs/CONTRACT.md "Pairing a receiver"): a
 * later read of the form without one is refused. Otherwise a hub or a module could drop the field, the code the person
 * sends would not be kept, and the pairing it starts could not be checked against it.
 *
 * Ported from ios/HubKit/Sources/HubKit/Tabs/FormSealPins.swift (family-hub v1.23.0): a file in place of the Keychain.
 *
 * @param file where they outlive the process; null keeps them in memory. A file that does not read is a failure, never
 *   "none seen"; signing out of a hub ([deleteAll]) removes such a file.
 */
class FormPins(private val file: File? = null) {
    private data class Entry(val origin: String, val module: String, val form: String, val field: String)

    private var memory: Set<Entry> = emptySet()

    /**
     * Whether the form still has every such field it ever had; if it does, the ones in [fields] are remembered. Throws
     * [FormPinsException].
     */
    @Synchronized
    fun check(fields: Set<String>, origin: HubOrigin, module: String, form: String): Boolean {
        val all = read()
        val seen = all.filter { it.origin == origin.string && it.module == module && it.form == form }.map { it.field }
        if (!fields.containsAll(seen)) return false
        if (seen.size < fields.size) write(all + fields.map { Entry(origin.string, module, form, it) })
        return true
    }

    /** Forgets every form of a hub (signing out of it, removing it). Throws [FormPinsException]. */
    @Synchronized
    fun deleteAll(origin: HubOrigin) {
        val left = try {
            read().filterNot { it.origin == origin.string }.toSet()
        } catch (_: FormPinsException) {
            emptySet()
        }
        write(left)
    }

    private fun read(): Set<Entry> = if (file == null) {
        memory
    } else {
        try {
            if (file.exists()) {
                HubJson.parse(file.readBytes()).obj().list("fields") {
                    val o = it.obj()
                    Entry(o.string("origin"), o.string("module"), o.string("form"), o.string("field"))
                }.toSet()
            } else {
                emptySet()
            }
        } catch (e: IOException) {
            throw FormPinsException(e)
        } catch (e: SerializationException) {
            throw FormPinsException(e)
        }
    }

    private fun write(entries: Set<Entry>) {
        memory = entries
        if (file == null) return
        try {
            if (entries.isEmpty()) {
                if (!file.delete() && file.exists()) throw IOException("not deleted")
                return
            }
            val list = entries.map {
                JsonObject(
                    mapOf(
                        "origin" to JsonPrimitive(it.origin),
                        "module" to JsonPrimitive(it.module),
                        "form" to JsonPrimitive(it.form),
                        "field" to JsonPrimitive(it.field),
                    ),
                )
            }
            replaceFile(file, JsonObject(mapOf("fields" to JsonArray(list))).toString().encodeToByteArray())
        } catch (e: IOException) {
            throw FormPinsException(e)
        }
    }
}
