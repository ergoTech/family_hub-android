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
import java.time.Instant

// Trust on first use of a module's receivers (docs/CONTRACT.md "Receivers and the envelope", docs/PUSH.md
// "Confirmations" step 4): the first time a receiver id of a module shows up, the person trusts its identity key in a
// step of its own; the key is pinned per hub, module and receiver id, and a later different key for that id is refused.
//
// Ported from ios/HubKit/Sources/HubKit/Confirm/ReceiverPins.swift (family-hub v1.23.0): a file in place of the
// Keychain. A pin is public (a key, a name, a date); what matters is that nobody else can write it.

/** A receiver the person trusted: its identity key, the name it had, and since when. */
data class ReceiverPin(
    val origin: HubOrigin,
    val module: String,
    val receiver: String,
    /** The identity key, base64url of 65 bytes. */
    val identity: String,
    val name: String,
    val pinnedAt: Instant,
) {
    /** What the person compares; "" for a key that is none. */
    val fingerprint: String
        get() = try {
            ConfirmFormat.fingerprint(ConfirmFormat.decodeKey(identity))
        } catch (_: ConfirmException) {
            ""
        }

    internal fun isOf(origin: HubOrigin, module: String, receiver: String) =
        this.origin == origin && this.module == module && this.receiver == receiver
}

/** The pins could not be read or written, or there is a pin already where a new one was to be saved. */
class ReceiverPinException(cause: Throwable? = null) : Exception("receiver pins", cause)

/** Where the pins live. Every method throws [ReceiverPinException]. */
interface ReceiverPinStore {
    fun pin(origin: HubOrigin, module: String, receiver: String): ReceiverPin? =
        pins(origin).firstOrNull { it.isOf(origin, module, receiver) }

    /** Every pin of one hub. */
    fun pins(origin: HubOrigin): List<ReceiverPin>

    /** Adds a pin; refused when there is one for that receiver, so none is ever replaced: "Forget" deletes it first. */
    fun save(pin: ReceiverPin)

    /** "Forget": the receiver is asked about again. No error when there is none. */
    fun delete(origin: HubOrigin, module: String, receiver: String)

    /** Forgets every pin of one hub (signing out of it, removing it). */
    fun deleteAll(origin: HubOrigin)
}

/** Pins in memory: tests and fake hubs. */
class InMemoryReceiverPinStore(pins: List<ReceiverPin> = emptyList()) : ReceiverPinStore {
    private val all = pins.toMutableList()

    @Synchronized
    override fun pins(origin: HubOrigin): List<ReceiverPin> = all.filter { it.origin == origin }

    @Synchronized
    override fun save(pin: ReceiverPin) {
        if (all.any { it.isOf(pin.origin, pin.module, pin.receiver) }) throw ReceiverPinException()
        all += pin
    }

    @Synchronized
    override fun delete(origin: HubOrigin, module: String, receiver: String) {
        all.removeAll { it.isOf(origin, module, receiver) }
    }

    @Synchronized
    override fun deleteAll(origin: HubOrigin) {
        all.removeAll { it.origin == origin }
    }
}

/**
 * The pins in one JSON [file] of the app's own (on Android in `noBackupFilesDir`: a pin is this device's word, as the
 * iPhone's `ThisDeviceOnly`). A file that does not read is a failure, never "no pins": a receiver must not look new
 * because its pin was lost. Signing out of a hub ([deleteAll]) removes such a file, and with it every pin.
 */
class FileReceiverPinStore(private val file: File) : ReceiverPinStore {
    private val lock = Any()

    override fun pins(origin: HubOrigin): List<ReceiverPin> = synchronized(lock) { read().filter { it.origin == origin } }

    override fun save(pin: ReceiverPin): Unit = synchronized(lock) {
        val all = read()
        if (all.any { it.isOf(pin.origin, pin.module, pin.receiver) }) throw ReceiverPinException()
        write(all + pin)
    }

    override fun delete(origin: HubOrigin, module: String, receiver: String): Unit = synchronized(lock) {
        val all = read()
        val left = all.filterNot { it.isOf(origin, module, receiver) }
        if (left.size != all.size) write(left)
    }

    override fun deleteAll(origin: HubOrigin): Unit = synchronized(lock) {
        val left = try {
            read().filterNot { it.origin == origin }
        } catch (_: ReceiverPinException) {
            emptyList()
        }
        if (left.isNotEmpty()) write(left) else if (!file.delete() && file.exists()) throw ReceiverPinException()
    }

    private fun read(): List<ReceiverPin> = try {
        if (file.exists()) HubJson.parse(file.readBytes()).obj().list("pins", ::pin) else emptyList()
    } catch (e: IOException) {
        throw ReceiverPinException(e)
    } catch (e: SerializationException) {
        throw ReceiverPinException(e)
    }

    private fun pin(json: JsonElement): ReceiverPin {
        val o = json.obj()
        return ReceiverPin(
            origin = HubOrigin.parse(o.string("origin")) ?: throw SerializationException("not a hub"),
            module = o.string("module"),
            receiver = o.string("receiver"),
            identity = o.string("identity"),
            name = o.string("name"),
            pinnedAt = o.required("pinned_at").time(),
        )
    }

    private fun write(pins: List<ReceiverPin>) {
        val list = pins.map {
            JsonObject(
                mapOf(
                    "origin" to JsonPrimitive(it.origin.string),
                    "module" to JsonPrimitive(it.module),
                    "receiver" to JsonPrimitive(it.receiver),
                    "identity" to JsonPrimitive(it.identity),
                    "name" to JsonPrimitive(it.name),
                    "pinned_at" to JsonPrimitive(HubJson.formatTime(it.pinnedAt)),
                ),
            )
        }
        try {
            replaceFile(file, JsonObject(mapOf("pins" to JsonArray(list))).toString().encodeToByteArray())
        } catch (e: IOException) {
            throw ReceiverPinException(e)
        }
    }
}
