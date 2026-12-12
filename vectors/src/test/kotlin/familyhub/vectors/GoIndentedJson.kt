package familyhub.vectors

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * JSON text laid out as Go's `json.MarshalIndent(v, "", "  ")` lays it out, members in the order of the elements
 * given: the layout of the gatekeeper's own vector file, so a file of ours can be compared with it byte for byte.
 * Strings: `"`, `\\`, `\n`, `\r`, `\t` escaped short, other control characters and `<`, `>`, `&`, U+2028, U+2029 as
 * `\uXXXX` (Go's HTML-safe escaping); `/` never. Enough for the vectors here, which hold ASCII text only; not every
 * Go release writes `\b` and `\f` the same way, so a vector with those would need a look.
 */
object GoIndentedJson {
    fun encode(element: JsonElement): String = StringBuilder().also { write(it, element, "") }.toString()

    private fun write(out: StringBuilder, element: JsonElement, indent: String) {
        when (element) {
            is JsonObject -> {
                if (element.isEmpty()) {
                    out.append("{}")
                    return
                }
                out.append("{\n")
                element.entries.forEachIndexed { index, (key, value) ->
                    out.append(indent).append("  ")
                    string(out, key)
                    out.append(": ")
                    write(out, value, "$indent  ")
                    if (index < element.size - 1) out.append(',')
                    out.append('\n')
                }
                out.append(indent).append('}')
            }
            is JsonArray -> {
                if (element.isEmpty()) {
                    out.append("[]")
                    return
                }
                out.append("[\n")
                element.forEachIndexed { index, value ->
                    out.append(indent).append("  ")
                    write(out, value, "$indent  ")
                    if (index < element.size - 1) out.append(',')
                    out.append('\n')
                }
                out.append(indent).append(']')
            }
            JsonNull -> out.append("null")
            is JsonPrimitive -> if (element.isString) string(out, element.content) else out.append(element.content)
        }
    }

    private fun string(out: StringBuilder, text: String) {
        out.append('"')
        for (char in text) {
            when {
                char == '"' -> out.append("\\\"")
                char == '\\' -> out.append("\\\\")
                char == '\n' -> out.append("\\n")
                char == '\r' -> out.append("\\r")
                char == '\t' -> out.append("\\t")
                char.code < 0x20 || char in "<>&" || char.code == 0x2028 || char.code == 0x2029 ->
                    out.append("\\u").append("%04x".format(char.code))
                else -> out.append(char)
            }
        }
        out.append('"')
    }
}
