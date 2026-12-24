package familyhub.fakehub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The sample families, modules and messages ship with the app (the demo stands on this module): their words are English,
 * with Ukrainian where a module gives a second language. The app has no Russian.
 */
class SampleWordsTest {
    @Test
    fun theSampleDataHasNoRussian() {
        val sources = File("src/main/kotlin").walk().filter { it.extension == "kt" }.toList()
        assertTrue("the sources are found", sources.any { it.name == "FakeHubSeed.kt" })
        val found = sources.flatMap { file ->
            file.readLines().withIndex()
                .filter { (_, line) -> line.any { it in RUSSIAN_ONLY } }
                .map { (i, line) -> "${file.name}:${i + 1}: ${line.trim()}" }
        }
        assertEquals(emptyList<String>(), found)
    }

    private companion object {
        /** The letters of Russian that Ukrainian does not have: yo, hard sign, yery, e; small and capital. */
        const val RUSSIAN_ONLY = "\u0451\u044A\u044B\u044D\u0401\u042A\u042B\u042D"
    }
}
