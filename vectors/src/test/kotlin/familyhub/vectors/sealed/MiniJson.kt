package familyhub.vectors.sealed

/**
 * Just enough JSON (RFC 8259) for the vector files: objects, arrays, strings, numbers, true, false and null. Numbers
 * stay as their text. The tests need no JSON library for this.
 */
object MiniJson {
    fun parse(text: String): Any? {
        val parser = Parser(text)
        val value = parser.value()
        parser.whitespace()
        check(parser.atEnd()) { "JSON: text after the value at ${parser.position}" }
        return value
    }

    @Suppress("UNCHECKED_CAST")
    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw IllegalStateException("JSON: not an object")

    /** [text] as a JSON string, as JSON.stringify writes it: only the quote, the backslash and controls escaped. */
    fun quote(text: String): String = buildString {
        append('"')
        for (c in text) {
            when {
                c == '"' -> append('\\').append('"')
                c == '\\' -> append('\\').append('\\')
                c == '\n' -> append('\\').append('n')
                c == '\r' -> append('\\').append('r')
                c == '\t' -> append('\\').append('t')
                c < ' ' -> append('\\').append('u').append("%04x".format(c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    private class Parser(private val s: String) {
        var position = 0

        fun atEnd() = position == s.length

        fun whitespace() {
            while (position < s.length && s[position] in " \t\r\n") position++
        }

        fun value(): Any? {
            whitespace()
            check(position < s.length) { "JSON: no value at $position" }
            return when (s[position]) {
                '{' -> objectValue()
                '[' -> arrayValue()
                '"' -> stringValue()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> numberValue()
            }
        }

        private fun expect(c: Char) {
            check(position < s.length && s[position] == c) { "JSON: '$c' expected at $position" }
            position++
        }

        private fun objectValue(): Map<String, Any?> {
            expect('{')
            val result = LinkedHashMap<String, Any?>()
            whitespace()
            if (position < s.length && s[position] == '}') {
                position++
                return result
            }
            while (true) {
                whitespace()
                val key = stringValue()
                check(key !in result) { "JSON: duplicate key $key" }
                whitespace()
                expect(':')
                result[key] = value()
                whitespace()
                if (position < s.length && s[position] == ',') {
                    position++
                    continue
                }
                expect('}')
                return result
            }
        }

        private fun arrayValue(): List<Any?> {
            expect('[')
            val result = ArrayList<Any?>()
            whitespace()
            if (position < s.length && s[position] == ']') {
                position++
                return result
            }
            while (true) {
                result += value()
                whitespace()
                if (position < s.length && s[position] == ',') {
                    position++
                    continue
                }
                expect(']')
                return result
            }
        }

        private fun stringValue(): String {
            expect('"')
            val out = StringBuilder()
            while (true) {
                check(position < s.length) { "JSON: unterminated string" }
                val c = s[position++]
                when {
                    c == '"' -> return out.toString()
                    c == '\\' -> {
                        check(position < s.length) { "JSON: unterminated escape" }
                        when (val e = s[position++]) {
                            '"', '\\', '/' -> out.append(e)
                            'b' -> out.append('\b')
                            'f' -> out.append(Char(0x0C))
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                check(position + 4 <= s.length) { "JSON: short escape" }
                                out.append(Char(s.substring(position, position + 4).toInt(16)))
                                position += 4
                            }
                            else -> error("JSON: bad escape at $position")
                        }
                    }
                    c < ' ' -> error("JSON: a control character in a string at $position")
                    else -> out.append(c)
                }
            }
        }

        private fun literal(word: String, result: Any?): Any? {
            check(s.startsWith(word, position)) { "JSON: bad literal at $position" }
            position += word.length
            return result
        }

        private fun numberValue(): String {
            val start = position
            while (position < s.length && s[position] in "+-0123456789.eE") position++
            check(position > start) { "JSON: unexpected '${s[start]}' at $start" }
            return s.substring(start, position)
        }
    }
}
