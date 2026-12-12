package familyhub.hubkit.client

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

/**
 * A syntax check of JSON text by RFC 8259, run before kotlinx.serialization reads it. kotlinx.serialization, even
 * without `isLenient`, takes `TRUE` and `True` for `true`, numbers with leading zeros (`01`), control characters inside
 * strings and escaped lone surrogates; Foundation's `JSONDecoder` refuses them all, and so does this check. It also
 * refuses an object with the same key twice: Foundation keeps the first value, kotlinx.serialization the last, and a
 * body the two platforms would read differently is not the hub's (Go never writes one).
 */
internal object StrictJson {
    /** Arrays and objects nested deeper than this are refused: Foundation's `JSONDecoder` reads 512 and refuses 513
     *  (checked on macOS 26). */
    const val MAX_DEPTH = 512

    /** Throws [SerializationException] unless [text] is one JSON value, with only white space around it. */
    fun check(text: String) {
        val p = Parser(text)
        p.whitespace()
        p.value(0)
        p.whitespace()
        if (p.i != text.length) p.fail("text after the value")
    }

    private class Parser(val s: String) {
        var i = 0

        fun fail(what: String): Nothing = throw SerializationException("not JSON at $i: $what")

        fun whitespace() {
            while (i < s.length && (s[i] == ' ' || s[i] == '\t' || s[i] == '\n' || s[i] == '\r')) i++
        }

        fun value(depth: Int) {
            if (depth >= MAX_DEPTH) fail("nested too deep")
            if (i >= s.length) fail("no value")
            when (s[i]) {
                '{' -> obj(depth)
                '[' -> array(depth)
                '"' -> string()
                't' -> literal("true")
                'f' -> literal("false")
                'n' -> literal("null")
                else -> if (s[i] == '-' || s[i] in '0'..'9') number() else fail("not a value")
            }
        }

        private fun obj(depth: Int) {
            i++
            whitespace()
            if (i < s.length && s[i] == '}') {
                i++
                return
            }
            val keys = HashSet<String>()
            while (true) {
                if (i >= s.length || s[i] != '"') fail("no key")
                if (!keys.add(string())) fail("a key twice")
                whitespace()
                expect(':')
                whitespace()
                value(depth + 1)
                whitespace()
                if (i < s.length && s[i] == ',') {
                    i++
                    whitespace()
                    continue
                }
                expect('}')
                return
            }
        }

        private fun array(depth: Int) {
            i++
            whitespace()
            if (i < s.length && s[i] == ']') {
                i++
                return
            }
            while (true) {
                value(depth + 1)
                whitespace()
                if (i < s.length && s[i] == ',') {
                    i++
                    whitespace()
                    continue
                }
                expect(']')
                return
            }
        }

        private fun expect(c: Char) {
            if (i >= s.length || s[i] != c) fail("no '$c'")
            i++
        }

        private fun literal(word: String) {
            if (!s.startsWith(word, i)) fail("not a value")
            i += word.length
        }

        /** `-? (0 | [1-9][0-9]*) (. [0-9]+)? ([eE] [+-]? [0-9]+)?` */
        private fun number() {
            if (s[i] == '-') i++
            if (i < s.length && s[i] == '0') {
                i++
            } else {
                if (i >= s.length || s[i] !in '1'..'9') fail("not a number")
                digits()
            }
            if (i < s.length && s[i] == '.') {
                i++
                if (i >= s.length || s[i] !in '0'..'9') fail("not a number")
                digits()
            }
            if (i < s.length && (s[i] == 'e' || s[i] == 'E')) {
                i++
                if (i < s.length && (s[i] == '+' || s[i] == '-')) i++
                if (i >= s.length || s[i] !in '0'..'9') fail("not a number")
                digits()
            }
        }

        private fun digits() {
            while (i < s.length && s[i] in '0'..'9') i++
        }

        /** Reads a string from its opening quote and returns its value. */
        fun string(): String {
            i++
            val out = StringBuilder()
            while (true) {
                if (i >= s.length) fail("an unterminated string")
                val c = s[i]
                when {
                    c == '"' -> {
                        i++
                        return out.toString()
                    }
                    c < ' ' -> fail("a control character in a string")
                    c == '\\' -> escape(out)
                    else -> {
                        out.append(c)
                        i++
                    }
                }
            }
        }

        private fun escape(out: StringBuilder) {
            i++
            if (i >= s.length) fail("an unterminated escape")
            when (val e = s[i++]) {
                '"', '\\', '/' -> out.append(e)
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'n' -> out.append('\n')
                'r' -> out.append('\r')
                't' -> out.append('\t')
                'u' -> {
                    val unit = hex4()
                    when {
                        Character.isHighSurrogate(unit) -> {
                            if (!s.startsWith("\\u", i)) fail("a lone surrogate")
                            i += 2
                            val low = hex4()
                            if (!Character.isLowSurrogate(low)) fail("a lone surrogate")
                            out.append(unit).append(low)
                        }
                        Character.isLowSurrogate(unit) -> fail("a lone surrogate")
                        else -> out.append(unit)
                    }
                }
                else -> fail("a bad escape")
            }
        }

        private fun hex4(): Char {
            if (i + 4 > s.length) fail("a short \\u escape")
            var v = 0
            repeat(4) {
                val d = Character.digit(s[i++], 16)
                if (d < 0) fail("a bad \\u escape")
                v = v * 16 + d
            }
            return v.toChar()
        }
    }
}

/**
 * A Boolean that must be the literal `true` or `false`: kotlinx.serialization also takes the strings `"true"` and
 * `"false"`, which Foundation refuses. Every Boolean field of a hub model uses it.
 */
object StrictBoolean : KSerializer<Boolean> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("familyhub.StrictBoolean", PrimitiveKind.BOOLEAN)

    override fun deserialize(decoder: Decoder): Boolean = strictBoolean(decoder)

    override fun serialize(encoder: Encoder, value: Boolean) = encoder.encodeBoolean(value)
}

/**
 * An Int that must be a JSON integer (`-?(0|[1-9][0-9]*)`, in range): kotlinx.serialization also takes it in quotes
 * and with an exponent, which Foundation partly refuses. Every Int field of a hub model uses it.
 */
object StrictInt : KSerializer<Int> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("familyhub.StrictInt", PrimitiveKind.INT)

    override fun deserialize(decoder: Decoder): Int {
        val p = primitive(decoder)
        if (p.isString || !INTEGER.matches(p.content)) throw SerializationException("not an integer")
        return p.content.toIntOrNull() ?: throw SerializationException("an integer out of range")
    }

    override fun serialize(encoder: Encoder, value: Int) = encoder.encodeInt(value)

    private val INTEGER = Regex("-?(0|[1-9][0-9]*)")
}

internal fun strictBoolean(decoder: Decoder): Boolean {
    val p = primitive(decoder)
    if (!p.isString) {
        if (p.content == "true") return true
        if (p.content == "false") return false
    }
    throw SerializationException("not a boolean")
}

private fun primitive(decoder: Decoder): JsonPrimitive {
    val json = decoder as? JsonDecoder ?: throw SerializationException("a hub model reads only from JSON")
    return json.decodeJsonElement() as? JsonPrimitive ?: throw SerializationException("not a primitive")
}
