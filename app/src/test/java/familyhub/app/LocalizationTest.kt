package familyhub.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * The 14 languages of the app: every translatable string exists in every language, keeps the placeholders of the
 * English text and, if it is a plural, has the plural categories of its language. The counterpart of the iPhone app's
 * `LocalizationTests`, run over `res/values*`.
 */
class LocalizationTest {
    /** A `<string>` has the single form "", a `<plurals>` one form per quantity. */
    private data class Text(val plural: Boolean, val forms: Map<String, String>)

    /** CLDR plural categories of each language, the same table as the iPhone app's `CatalogueCheck`. */
    private val categories: Map<String, Set<String>> = buildMap {
        val oneOther = setOf("one", "other")
        val slavic = setOf("one", "few", "many", "other")
        val romance = setOf("one", "many", "other")
        for (folder in listOf("values", "values-de", "values-nl", "values-tr")) put(folder, oneOther)
        for (folder in listOf("values-ru", "values-uk", "values-pl")) put(folder, slavic)
        for (folder in listOf("values-es", "values-fr", "values-it", "values-pt-rBR")) put(folder, romance)
        put("values-ar", setOf("zero", "one", "two", "few", "many", "other"))
        for (folder in listOf("values-b+zh+Hans", "values-b+zh+Hant")) put(folder, setOf("other"))
    }

    private val resources = File("src/main/res")

    /** The translatable strings and plurals of one `values*` folder, from all its files. */
    private fun read(folder: String): Map<String, Text> {
        val files = File(resources, folder).listFiles { file -> file.extension == "xml" }.orEmpty()
        val texts = mutableMapOf<String, Text>()
        for (file in files.sorted()) {
            for ((name, text) in parse(file.readText())) {
                assertTrue("$folder: $name is declared twice", texts.put(name, text) == null)
            }
        }
        return texts
    }

    private fun parse(xml: String): List<Pair<String, Text>> {
        val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xml.byteInputStream())
        return document.documentElement.elements()
            .filter { it.tagName == "string" || it.tagName == "plurals" }
            .filter { it.getAttribute("translatable") != "false" }
            .map { element ->
                val plural = element.tagName == "plurals"
                val forms = if (plural) {
                    element.elements().associate { it.getAttribute("quantity") to it.textContent }
                } else {
                    mapOf("" to element.textContent)
                }
                element.getAttribute("name") to Text(plural, forms)
            }
    }

    private fun Element.elements(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private val specifier = Regex("""%%|%(?:(\d+)\$)?[-#+0,(]*\d*(?:\.\d+)?([a-zA-Z])""")

    private fun specifiers(text: String): List<MatchResult> = specifier.findAll(text).filter { it.value != "%%" }.toList()

    /** How many placeholders of each type: "%s %s" differs from "%s", and `%s` is the same as `%1$s`. */
    private fun counts(text: String): Set<String> =
        specifiers(text)
            .groupingBy { it.groupValues[2] }
            .eachCount()
            .flatMap { (type, count) -> (1..count).map { "%$type#$it" } }
            .toSet()

    /** Which argument each placeholder reads and as what type: a translation may not read one the source does not. */
    private fun arguments(text: String): Set<String> =
        specifiers(text)
            .mapIndexed { index, match -> match.groupValues[1].ifEmpty { "${index + 1}" } + match.groupValues[2] }
            .toSet()

    private fun problems(english: Map<String, Text>, folder: String, texts: Map<String, Text>): List<String> {
        val problems = mutableListOf<String>()
        for (name in english.keys - texts.keys) problems += "$folder: $name is missing"
        for (name in texts.keys - english.keys) problems += "$folder: $name is not in values"
        for ((name, text) in texts) {
            val source = english[name] ?: continue
            if (text.plural != source.plural) {
                problems += "$folder: $name is a ${if (text.plural) "plural" else "string"}, unlike values"
                continue
            }
            if (text.plural && text.forms.keys != categories.getValue(folder)) {
                problems += "$folder: $name has ${text.forms.keys}, expected ${categories.getValue(folder)}"
            }
            val expected = source.forms.values.flatMap { counts(it) }.toSet()
            val readable = source.forms.values.flatMap { arguments(it) }.toSet()
            for ((quantity, value) in text.forms) {
                val found = counts(value)
                // A plural form may leave the number out (Arabic's "two"), but adds nothing of its own.
                val fits = if (text.plural) expected.containsAll(found) else found == expected
                if (value.isBlank() || !fits || !readable.containsAll(arguments(value))) {
                    val wanted = source.forms.values.flatMap { form -> specifiers(form).map { it.value } }.distinct()
                    problems += "$folder: $name $quantity has ${specifiers(value).map { it.value }}, expected $wanted"
                }
            }
        }
        return problems
    }

    @Test
    fun theResourceFoldersAreThoseOfTheFourteenLanguages() {
        val translated = resources.listFiles { folder -> folder.name.startsWith("values") }.orEmpty()
            .filter { read(it.name).isNotEmpty() }
            .map { it.name }
            .toSet()
        assertEquals(categories.keys, translated)
    }

    @Test
    fun everyStringIsInEveryLanguageWithItsPlaceholdersAndPluralForms() {
        val english = read("values")
        assertTrue("no strings in values", english.isNotEmpty())
        val problems = categories.keys.flatMap { problems(english, it, read(it)) }
        assertTrue("${problems.size} problems: ${problems.take(20)}", problems.isEmpty())
    }

    @Test
    fun theChecksCatchBrokenResources() {
        fun texts(body: String) = parse("<resources>$body</resources>").toMap()
        val english = texts(
            """
            <string name="joined">%1${'$'}s joined %2${'$'}s</string>
            <string name="gone">Gone</string>
            <string name="swapped">%1${'$'}s %2${'$'}d</string>
            <string name="ratio">Ratio</string>
            <plurals name="days"><item quantity="one">%d day</item><item quantity="other">%d days</item></plurals>
            """,
        )
        val russian = texts(
            """
            <string name="joined">%s joined</string>
            <string name="extra">Extra</string>
            <string name="swapped">%1${'$'}d %2${'$'}s</string>
            <string name="ratio">100% sure, %.1f</string>
            <plurals name="days"><item quantity="one">%d day</item><item quantity="other">%d %s</item></plurals>
            """,
        )
        assertEquals(
            listOf(
                "values-ru: gone is missing",
                "values-ru: extra is not in values",
                "values-ru: joined  has [%s], expected [%1${'$'}s, %2${'$'}s]",
                "values-ru: swapped  has [%1${'$'}d, %2${'$'}s], expected [%1${'$'}s, %2${'$'}d]",
                "values-ru: ratio  has [%.1f], expected []",
                "values-ru: days has [one, other], expected [one, few, many, other]",
                "values-ru: days other has [%d, %s], expected [%d]",
            ),
            problems(english, "values-ru", russian),
        )
    }
}
