package familyhub.hubkit.live

import familyhub.hubkit.client.HubJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

// A live session's wire (`fh:docs/CONTRACT.md`, "Live sessions"; `fh:pkg/contract/live.go`): a module streams its screen
// to one person's viewer, one JPEG frame after another, and gets that person's pointer, wheel, keys and text back. The
// hub relays both ways and checks the person; it reads nothing. Everything the module sends is untrusted here: a frame is
// decoded only as a JPEG of a bounded size ([LiveJpeg]), and the page's title and address are plain text with their
// format characters taken out ([LiveText]).
//
// Ported from `fh:ios/HubKit/Sources/HubKit/Live/LiveWire.swift` (family-hub v1.22.0). `paste`, `navigate`, `reload`,
// `tap` and `notice` are the web viewer's (`fh:web/src/lib/live.ts`, the same tag): the iPhone app has none of them there.
//
// What the person types, pastes or opens, and what the page shows, must never reach a log: every type that carries it
// prints none of it.

/** The fixed names and limits of the wire. */
object LiveWire {
    /** The type byte of a binary message that carries one full JPEG frame (`contract.LiveFrame`). */
    const val FRAME_TYPE: Byte = 0x01

    /** The largest binary message the hub relays, its type byte included (`LiveMaxBinary`). */
    const val MAX_BINARY = 512 shl 10

    /** The largest text message either way (`LiveMaxText`): past it the hub closes the viewer. */
    const val MAX_TEXT = 8 shl 10

    /** The largest text a `text` input may carry, in UTF-8 bytes (`LiveMaxTextInput`). */
    const val MAX_TEXT_INPUT = 4 shl 10

    /** The most characters (Unicode code points) of one paste in all its parts (`LivePasteMax`). */
    const val PASTE_MAX = 20_000

    /** The most UTF-8 bytes of the text of one part of a paste (`LivePastePartBytes`). */
    const val PASTE_PART_BYTES = 6_000

    /** The longest address `navigate` sends, in characters. */
    const val MAX_ADDRESS = 2_048

    /** One notch of a real wheel (`LiveWheelNotch`). */
    const val WHEEL_NOTCH = 100

    /** A frame's size before the module's `meta` says otherwise. */
    val DEFAULT_SIZE = LiveSize(1280, 800)

    private val SESSION = Regex("l-[0-9a-f]{16}")
    private val MODULE = Regex("[a-z][a-z0-9-]{1,30}")

    /** A session id of the hub's form (`LiveSessionPattern`). */
    fun isSessionId(s: String): Boolean = SESSION.matches(s)

    /** A module id of the manifest's form. */
    fun isModuleId(s: String): Boolean = MODULE.matches(s)

    /**
     * The viewer's WebSocket path at the hub; null for a module id that is not a hub module id, or a session id that is
     * not of the hub's form.
     */
    fun viewerPath(module: String, session: String): String? =
        if (isModuleId(module) && isSessionId(session)) "/api/account/modules/$module/live/$session" else null
}

/** A frame's size in the page's pixels. */
data class LiveSize(val width: Int, val height: Int) {
    /** Width over height; 1.6 for a size that is not one. */
    val aspect: Double get() = if (width > 0 && height > 0) width.toDouble() / height else 1.6
}

/** A rectangle over the frame, 0…1. */
data class LiveRect(val x: Double, val y: Double, val width: Double, val height: Double) {
    val midX: Double get() = x + width / 2
    val midY: Double get() = y + height / 2

    fun contains(px: Double, py: Double): Boolean = px >= x && px < x + width && py >= y && py < y + height
}

/**
 * The module's `meta`: the frame's size, the page's title and its address. Title and address are the page's words, shown
 * strictly as text.
 */
data class LiveMeta(val size: LiveSize, val title: String = "", val url: String = "") {
    override fun toString() = "LiveMeta($size, redacted)"
}

/**
 * The module's `state`: `live`, `waiting`, `watching`, `done` or `ended` (any other word is kept as it came), with an
 * optional reason. The app shows its own words for the reasons it knows, never the module's string.
 */
data class LiveModuleState(val state: String, val reason: String = "") {
    /** Why an `ended` came, when its reason is a token the viewers know. */
    val endReason: LiveEndReason? get() = LiveEndReason.entries.firstOrNull { state == "ended" && it.wire == reason }

    /** `watching`: the screen is view-only, and no input goes to the page until the person takes control. */
    val isWatching: Boolean get() = state == "watching"

    /** Why a `live` came, when its reason is a token the viewers know. */
    val controlReason: LiveControlReason? get() = LiveControlReason.entries.firstOrNull { state == "live" && it.wire == reason }

    /**
     * Why a `live`, `waiting` or `watching` came, when its reason says the program behind the screen restarted and the
     * screen goes on (`live` with `handoff` is only a [controlReason]).
     */
    val restartReason: LiveRestartReason?
        get() = LiveRestartReason.entries.firstOrNull { (state == "live" || state == "waiting" || isWatching) && it.wire == reason }
}

/** The module's `ended` reasons the viewers know. */
enum class LiveEndReason(val wire: String) {
    /** The module closed the person's own screen because nobody used it for a while. */
    Idle("idle"),
}

/** The module's `live` reasons the viewers know. */
enum class LiveControlReason(val wire: String) {
    /** The assistant asked the person to step in while they were watching. */
    Handoff("handoff"),
}

/** The module's restart reasons the viewers know: the program behind the screen started again, and the screen goes on. */
enum class LiveRestartReason(val wire: String) {
    /** A page used too much memory. */
    Memory("memory"),

    /** It crashed. */
    Crash("crash"),
}

/** The kind of the page's focused field; any word this app does not know is [Other]. */
enum class LiveFieldKind(val wire: String) {
    Text("text"),
    Email("email"),
    Password("password"),
    Number("number"),
    Tel("tel"),
    Url("url"),
    Search("search"),
    Textarea("textarea"),

    /** A contenteditable element or a custom widget. */
    Other("other"),
}

/**
 * The module's `focus`: whether the page's focused element takes typing, and if so its kind, its `inputmode` and
 * `enterkeyhint` (lowercase tokens, "" when none), whether it asks for a one-time code, and its place over the frame
 * (null when the module did not say, or said it badly). Never the field's value or its length.
 */
data class LiveFocus(
    val editable: Boolean,
    val kind: LiveFieldKind = LiveFieldKind.Text,
    val mode: String = "",
    val enter: String = "",
    val otp: Boolean = false,
    val rect: LiveRect? = null,
) {
    companion object {
        /** Nothing that takes typing has the focus. */
        val BLUR = LiveFocus(editable = false)

        /** `editable` must be JSON's `true` for a field: anything else is a blur, and nothing else is read then. */
        internal fun decode(o: JsonObject): LiveFocus {
            if (!isTrue(o["editable"])) return BLUR
            val kind = o.string("kind")
            return LiveFocus(
                editable = true,
                kind = if (kind == null) LiveFieldKind.Text else LiveFieldKind.entries.firstOrNull { it.wire == kind } ?: LiveFieldKind.Other,
                mode = token(o["mode"]),
                enter = token(o["enter"]),
                otp = isTrue(o["otp"]),
                rect = rect(o),
            )
        }

        private fun isTrue(v: JsonElement?): Boolean = v is JsonPrimitive && !v.isString && v.booleanOrNull == true

        /** A short lowercase word of letters and dashes, as `inputmode` and `enterkeyhint` are; "" for anything else. */
        private fun token(v: JsonElement?): String {
            val s = (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ""
            // The length and the letters as they came: a letter that only lowercases to ASCII is none of ours.
            if (s.length !in 1..16 || !s.all { it in 'a'..'z' || it in 'A'..'Z' || it == '-' }) return ""
            return s.map { if (it in 'A'..'Z') it + ('a' - 'A') else it }.joinToString("")
        }

        /** The rectangle, clamped to the frame; null when a side is missing or it is empty. */
        private fun rect(o: JsonObject): LiveRect? {
            val (rx, ry, rw, rh) = listOf("x", "y", "w", "h").map { o.number(it) ?: return null }
            val x = rx.coerceIn(0.0, 1.0)
            val y = ry.coerceIn(0.0, 1.0)
            val w = rw.coerceIn(0.0, 1 - x)
            val h = rh.coerceIn(0.0, 1 - y)
            return if (w > 0 && h > 0) LiveRect(x, y, w, h) else null
        }
    }
}

/** The keys a phone sends as `key` (it types every other character as `text`), by a browser's names for them. */
enum class LiveKey(val wire: String) {
    Backspace("Backspace"),
    Enter("Enter"),
    Tab("Tab"),
}

/**
 * The module's `notice`: how the person's `paste` or `navigate` went, by a code the viewers know. The app shows its own
 * words for it, never the module's.
 */
sealed interface LiveNotice {
    /** The module's rules refused the address; the page stays as it was. */
    data object AddressRefused : LiveNotice

    /** The address was allowed, but the page did not open. */
    data object NavigateFailed : LiveNotice

    /** A paste came with no editable field focused. */
    data object NothingFocused : LiveNotice

    /** Only [n] of the [of] characters of a paste went in. */
    data class PastePartial(val n: Int, val of: Int) : LiveNotice

    /** The whole paste went in. */
    data object PasteDone : LiveNotice

    companion object {
        /** Null for a code this app does not know, and for a partial paste without two sane counts. */
        internal fun decode(o: JsonObject): LiveNotice? = when (o.string("code")) {
            "address_refused" -> AddressRefused
            "navigate_failed" -> NavigateFailed
            "nothing_focused" -> NothingFocused
            "paste_done" -> PasteDone
            "paste_partial" -> {
                val n = count(o, "n")
                val of = count(o, "of")
                if (n != null && of != null && n <= of && of > 0) PastePartial(n, of) else null
            }
            else -> null
        }

        private const val MAX_COUNT = 10_000_000.0

        private fun count(o: JsonObject, key: String): Int? =
            o.number(key)?.takeIf { it in 0.0..MAX_COUNT && it % 1 == 0.0 }?.toInt()
    }
}

/** A message to the viewer: the hub's own `session` first, then what the module sends. */
sealed interface LiveMessage {
    /**
     * The hub's first message on connect: the session's title as `live.create` stored it, the words the module wrote for
     * the person, attribution included. The hub drops a module's `session`.
     */
    data class Session(val title: String) : LiveMessage {
        override fun toString() = "Session(redacted)"
    }

    data class Meta(val meta: LiveMeta) : LiveMessage

    data class State(val state: LiveModuleState) : LiveMessage

    /** The page's focused field changed (a module may never send it). */
    data class Focus(val focus: LiveFocus) : LiveMessage

    /** Where the assistant clicked, 0…1 over the frame. The person's own taps never come back. */
    data class Tap(val x: Double, val y: Double) : LiveMessage

    data class Notice(val notice: LiveNotice) : LiveMessage

    /** One JPEG frame: the bytes after the type byte, not decoded yet. */
    class Frame(val jpeg: ByteArray) : LiveMessage {
        override fun equals(other: Any?) = other is Frame && jpeg.contentEquals(other.jpeg)

        override fun hashCode() = jpeg.contentHashCode()

        override fun toString() = "Frame(${jpeg.size} bytes)"
    }

    companion object {
        private const val MAX_SIDE = 16_384.0

        /**
         * A text message; null for anything the viewer skips: another type, too long, or text that is not exactly one
         * JSON object (a byte order mark, a comment, a second object or a key given twice: [HubJson] refuses them all, so
         * a module's `session` that the hub's filter could not read is not read here either).
         */
        fun decode(text: String): LiveMessage? {
            if (text.length > LiveWire.MAX_TEXT || text.encodeToByteArray().size > LiveWire.MAX_TEXT) return null
            val o = try {
                HubJson.parse(text) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            } ?: return null
            return when (o.string("t")) {
                "session" -> o.string("title")?.let { Session(LiveText.clean(it)) }
                "meta" -> {
                    val w = side(o, "w")
                    val h = side(o, "h")
                    val size = if (w != null && h != null) LiveSize(w, h) else LiveWire.DEFAULT_SIZE
                    Meta(LiveMeta(size, LiveText.clean(o.string("title").orEmpty()), LiveText.clean(o.string("url").orEmpty())))
                }
                "state" -> o.string("state")?.let { State(LiveModuleState(it, LiveText.clean(o.string("reason").orEmpty()))) }
                "focus" -> Focus(LiveFocus.decode(o))
                "tap" -> {
                    val x = o.number("x")
                    val y = o.number("y")
                    if (o.string("by") == "agent" && x != null && y != null) Tap(LiveInput.unit(x), LiveInput.unit(y)) else null
                }
                "notice" -> LiveNotice.decode(o)?.let(::Notice)
                else -> null
            }
        }

        private fun side(o: JsonObject, key: String): Int? = o.number(key)?.takeIf { it in 1.0..MAX_SIDE }?.toInt()

        /** A binary message: a frame when its type byte is a frame's, its size within the hub's limit and it starts as a JPEG. */
        fun decode(binary: ByteArray): LiveMessage? {
            if (binary.size !in 5..LiveWire.MAX_BINARY || binary[0] != LiveWire.FRAME_TYPE) return null
            if (!LiveJpeg.startsAsJpeg(binary, 1)) return null
            return Frame(binary.copyOfRange(1, binary.size))
        }
    }
}

/** What the viewer sends the module: the person's input and requests, always JSON text. */
sealed interface LiveInput {
    enum class Phase(val wire: String) { Down("down"), Move("move"), Up("up") }

    enum class KeyPhase(val wire: String) { Down("down"), Up("up") }

    /** A pointer event at x and y, 0…1 over the frame, with the left button. */
    data class Pointer(val phase: Phase, val x: Double, val y: Double) : LiveInput

    /** A scroll by dx and dy page pixels at x and y (0…1). A delta of [LiveWire.WHEEL_NOTCH] is one wheel notch. */
    data class Wheel(val x: Double, val y: Double, val dx: Double, val dy: Double) : LiveInput

    /** A key going down or up, with no modifiers. */
    data class Key(val phase: KeyPhase, val key: LiveKey) : LiveInput

    /** Text to type as it is; longer than [LiveWire.MAX_TEXT_INPUT] it is not sent ([pieces] cuts it). */
    data class Text(val text: String) : LiveInput {
        override fun toString() = "Text(redacted)"
    }

    /** Part [part] of [parts] (from 1) of the clipboard's text for the page's focused field ([pasteParts] makes them). */
    data class Paste(val text: String, val part: Int, val parts: Int) : LiveInput {
        override fun toString() = "Paste(redacted, $part of $parts)"
    }

    /** An address for the active tab; the module applies its assistant's own rules to it. */
    data class Navigate(val url: String) : LiveInput {
        override fun toString() = "Navigate(redacted)"
    }

    /** Reload the active tab. */
    data object Reload : LiveInput

    /** The person is finished. */
    data object Done : LiveInput

    /** The person wants control of a screen they watch. */
    data object Take : LiveInput

    /** The viewer's size in dp and its pixel scale. */
    data class Hello(val width: Int, val height: Int, val scale: Double) : LiveInput

    /** The message's JSON text; null for one past a limit of the wire, which is never sent. */
    val json: String?
        get() {
            val fields: List<Pair<String, JsonPrimitive>> = when (this) {
                is Pointer -> listOf(
                    "t" to JsonPrimitive("pointer"), "phase" to JsonPrimitive(phase.wire), "x" to number(unit(x)),
                    "y" to number(unit(y)), "button" to JsonPrimitive("left"),
                )
                is Wheel -> listOf(
                    "t" to JsonPrimitive("wheel"), "x" to number(unit(x)), "y" to number(unit(y)), "dx" to number(whole(dx)),
                    "dy" to number(whole(dy)),
                )
                is Key -> listOf(
                    "t" to JsonPrimitive("key"), "phase" to JsonPrimitive(phase.wire), "key" to JsonPrimitive(key.wire),
                    "code" to JsonPrimitive(key.wire),
                )
                is Text -> {
                    if (text.isEmpty() || utf8Size(text) > LiveWire.MAX_TEXT_INPUT) return null
                    listOf("t" to JsonPrimitive("text"), "text" to JsonPrimitive(text))
                }
                is Paste -> {
                    if (text.isEmpty() || part !in 1..parts || utf8Size(text) > LiveWire.PASTE_PART_BYTES) return null
                    listOf("t" to JsonPrimitive("paste"), "text" to JsonPrimitive(text), "part" to JsonPrimitive(part), "parts" to JsonPrimitive(parts))
                }
                is Navigate -> {
                    if (url.isEmpty()) return null
                    listOf("t" to JsonPrimitive("navigate"), "url" to JsonPrimitive(url))
                }
                Reload -> listOf("t" to JsonPrimitive("reload"))
                Done -> listOf("t" to JsonPrimitive("done"))
                Take -> listOf("t" to JsonPrimitive("take"))
                is Hello -> listOf(
                    "t" to JsonPrimitive("hello"), "w" to JsonPrimitive(width), "h" to JsonPrimitive(height),
                    "scale" to number(if (scale.isFinite()) scale else 1.0),
                )
            }
            // Sorted, as the Swift encoder writes them (`.sortedKeys`).
            val text = JsonObject(fields.sortedBy { it.first }.toMap()).toString()
            return text.takeIf { utf8Size(it) <= LiveWire.MAX_TEXT }
        }

    /** The clipboard's text cut for the wire: the messages in order, and how many of its characters they carry. */
    class PasteCut(val parts: List<Paste>, val sent: Int, val total: Int)

    companion object {
        private const val MAX_SCROLL = 10_000.0

        /** Room in a `text` or `paste` message for everything but its text. */
        private const val ENVELOPE = 64

        /** A coordinate clamped to 0…1 and rounded to 4 decimals (a tenth of a pixel on a 1280 px frame). */
        fun unit(v: Double): Double = if (v.isFinite()) Math.round(v.coerceIn(0.0, 1.0) * 10_000) / 10_000.0 else 0.0

        /** A scroll distance in whole pixels, at most 10 000 either way. */
        private fun whole(v: Double): Double = if (v.isFinite()) Math.round(v.coerceIn(-MAX_SCROLL, MAX_SCROLL)).toDouble() else 0.0

        /** A whole number without a fraction, as every JSON writer of the contract does. */
        private fun number(v: Double): JsonPrimitive = if (v % 1 == 0.0) JsonPrimitive(v.toLong()) else JsonPrimitive(v)

        private fun utf8Size(s: String): Int = s.encodeToByteArray().size

        /** [text] cut into pieces that each fit one [Text] as JSON writes it, never inside a character (a code point). */
        fun pieces(text: String): List<String> = cut(text.codePoints().toArray().asSequence()) { size, escaped ->
            size <= LiveWire.MAX_TEXT_INPUT && escaped <= LiveWire.MAX_TEXT - ENVELOPE
        }

        /**
         * The clipboard's [text] as `paste` messages: at most [LiveWire.PASTE_MAX] characters in all (the rest is not
         * sent, and the caller says so), split on character boundaries into parts of at most
         * [LiveWire.PASTE_PART_BYTES] bytes. Text that JSON escapes goes in smaller parts, so that every message keeps
         * within [LiveWire.MAX_TEXT].
         */
        fun pasteParts(text: String): PasteCut {
            val all = text.codePoints().toArray()
            val sent = minOf(all.size, LiveWire.PASTE_MAX)
            val texts = cut(all.asSequence().take(sent)) { size, escaped ->
                size <= LiveWire.PASTE_PART_BYTES && escaped <= LiveWire.MAX_TEXT - ENVELOPE
            }
            return PasteCut(texts.mapIndexed { i, t -> Paste(t, i + 1, texts.size) }, sent, all.size)
        }

        /** Cuts [text] before the character that would make a piece not [fits]: its UTF-8 bytes, and its bytes in JSON. */
        private fun cut(text: Sequence<Int>, fits: (size: Int, escaped: Int) -> Boolean): List<String> {
            val out = mutableListOf<String>()
            val piece = StringBuilder()
            var size = 0
            var escaped = 0
            for (cp in text) {
                val bytes = utf8Size(cp)
                val inJson = escapedSize(cp, bytes)
                if (piece.isNotEmpty() && !fits(size + bytes, escaped + inJson)) {
                    out += piece.toString()
                    piece.setLength(0)
                    size = 0
                    escaped = 0
                }
                piece.appendCodePoint(cp)
                size += bytes
                escaped += inJson
            }
            if (piece.isNotEmpty()) out += piece.toString()
            return out
        }

        // Half of a surrogate pair is written as one `?`, a byte; three is the bound for any other of its plane.
        private fun utf8Size(cp: Int): Int = when {
            cp < 0x80 -> 1
            cp < 0x800 -> 2
            cp < 0x10000 -> 3
            else -> 4
        }

        /** The bytes of a character inside a JSON string: two with a backslash, six as a `u` escape, else its UTF-8. */
        private fun escapedSize(cp: Int, bytes: Int): Int = when {
            cp == '"'.code || cp == '\\'.code -> 2
            cp < 0x20 -> 6
            else -> bytes
        }
    }
}

/** How a viewer's WebSocket ended: its close code (`contract.LiveClose…`, or a WebSocket one) and reason. */
data class LiveClose(val code: Int, val reason: String = "") {
    companion object {
        const val NORMAL = 1000

        /** The hub stops. */
        const val GOING_AWAY = 1001

        /** The line dropped without a close frame. */
        const val ABNORMAL = 1006

        /** Ended by the module (`live.delete`, or its WebSocket closed normally). */
        const val ENDED = 4000

        /** The session reached its end. */
        const val EXPIRED = 4001

        /** Another viewer opened the session. */
        const val REPLACED = 4002

        /** The person may no longer use the module, or their sign-in ended. */
        const val ACCESS = 4003

        /** No such session for this person. */
        const val UNKNOWN = 4004

        /** A limit was broken; reason `idle` after two minutes without a frame or input. */
        const val LIMITS = 4008

        /** The module cannot be reached. */
        const val UNAVAILABLE = 4009
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
