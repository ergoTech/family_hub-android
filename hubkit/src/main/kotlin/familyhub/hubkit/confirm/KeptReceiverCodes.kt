package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.required
import familyhub.hubkit.models.string
import familyhub.hubkit.models.time
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant

// Pairing a receiver (docs/CONTRACT.md "Pairing a receiver"): a module form's field with `pins: receiver` carries the
// fingerprint of a receiver the person is pairing, scanned from its QR code or typed. Once the form is sent from this
// phone, the value is kept here for ten minutes, per hub and module, and the module's next confirmation with `trust` is
// checked against it, so nobody compares fingerprints by eye. A fingerprint is public.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/KeptReceiverCodes.swift (family-hub v1.23.0): a file in place of
// UserDefaults.

/**
 * A receiver's code as people type or scan it, made comparable (Go's `wire.NormCode` in the vault module). The code is
 * base32, A–Z and 2–7, so a typed `0` reads as `O` and `1` as `I`.
 */
object ReceiverCode {
    /** The characters of a whole code. */
    const val LENGTH = 16

    fun normalized(text: String): String =
        text.filterNot { it in " -\t\n\r" }.uppercase().replace('0', 'O').replace('1', 'I')

    /** The code of an identity key (base64url of 65 bytes): its fingerprint, normalised. Null for a key that is none. */
    fun of(identity: String): String? = try {
        normalized(ConfirmFormat.fingerprint(ConfirmFormat.decodeKey(identity)))
    } catch (_: ConfirmException) {
        null
    }

    /** A code in groups of four, as a fingerprint is shown: `YWKM KTLR HZN7 PWC2`. */
    fun grouped(code: String): String = code.chunked(4).joinToString(" ")
}

/**
 * The receiver codes this phone sent with a form, per hub and module, each until it expires.
 *
 * @param file where they outlive the process; null keeps them in memory. What cannot be read or written counts as nothing
 *   kept: the person then enters the code on the confirmation's sheet.
 */
class KeptReceiverCodes(private val file: File? = null) {
    private class Entry(val origin: String, val module: String, val code: String, val until: Instant) {
        fun isOf(origin: HubOrigin, module: String) = this.origin == origin.string && this.module == module
    }

    private var memory = emptyList<Entry>()

    /** Keeps [value], normalised, for the module on the hub for [KEEP]. An empty one is not kept. */
    @Synchronized
    fun keep(value: String, origin: HubOrigin, module: String, now: Instant) {
        val code = ReceiverCode.normalized(value)
        if (code.isEmpty()) return
        val others = load(now).filterNot { it.isOf(origin, module) && it.code == code }
        val mine = others.filter { it.isOf(origin, module) } + Entry(origin.string, module, code, now + KEEP)
        store(others.filterNot { it.isOf(origin, module) } + mine.takeLast(MAX_PER_MODULE))
    }

    /** The codes kept for the module on the hub that have not expired at [now]. */
    @Synchronized
    fun codes(origin: HubOrigin, module: String, now: Instant): List<String> =
        load(now).filter { it.isOf(origin, module) }.map { it.code }

    /** Drops a code once it paired its receiver. */
    @Synchronized
    fun consume(code: String, origin: HubOrigin, module: String, now: Instant) =
        store(load(now).filterNot { it.isOf(origin, module) && it.code == code })

    /** Forgets every code of a hub (signing out of it, removing it). */
    @Synchronized
    fun deleteAll(origin: HubOrigin) = store(load(Instant.now()).filterNot { it.origin == origin.string })

    private fun load(now: Instant): List<Entry> {
        val all = if (file == null) memory else try {
            if (file.exists()) HubJson.parse(file.readBytes()).obj().list("codes", ::entry) else emptyList()
        } catch (_: IOException) {
            emptyList()
        } catch (_: SerializationException) {
            emptyList()
        }
        return all.filter { it.until > now }
    }

    private fun entry(json: JsonElement): Entry {
        val o = json.obj()
        return Entry(o.string("origin"), o.string("module"), o.string("code"), o.required("until").time())
    }

    private fun store(entries: List<Entry>) {
        if (file == null) {
            memory = entries
            return
        }
        try {
            if (entries.isEmpty()) {
                file.delete()
                return
            }
            val list = entries.map {
                JsonObject(
                    mapOf(
                        "origin" to JsonPrimitive(it.origin),
                        "module" to JsonPrimitive(it.module),
                        "code" to JsonPrimitive(it.code),
                        "until" to JsonPrimitive(HubJson.formatTime(it.until)),
                    ),
                )
            }
            replaceFile(file, JsonObject(mapOf("codes" to JsonArray(list))).toString().encodeToByteArray())
        } catch (_: IOException) {
            // Not kept: the sheet asks for the code.
        }
    }

    companion object {
        /** How long a code is kept after its form was sent. */
        val KEEP: Duration = Duration.ofMinutes(10)

        /** At most this many codes are kept per hub and module: the newest. */
        const val MAX_PER_MODULE = 8
    }
}
