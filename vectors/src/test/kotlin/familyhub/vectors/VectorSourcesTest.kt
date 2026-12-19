package familyhub.vectors

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** `vectors/SOURCES.md` pins every copied vector by its SHA-256 (`docs/PLAN.md`, 6.8). */
class VectorSourcesTest {
    /** A row of the table: the file and the SHA-256 recorded for it. */
    data class Row(val file: String, val sha256: String)

    @Test
    fun everyCopyHasTheRecordedHash() {
        val rows = rows(VectorFiles.dir.resolve("SOURCES.md").readText())
        assertTrue("SOURCES.md lists no vector", rows.isNotEmpty())
        for (row in rows) {
            val file = VectorFiles.dir.resolve(row.file)
            assertTrue("${row.file} is listed in SOURCES.md but missing", file.isFile)
            assertEquals("SHA-256 of ${row.file}", row.sha256, VectorFiles.sha256Hex(file.readBytes()))
        }
    }

    @Test
    fun everyVectorFileIsListed() {
        val listed = rows(VectorFiles.dir.resolve("SOURCES.md").readText()).map { it.file }.toSet()
        for (folder in listOf(VectorFiles.dir, VectorFiles.dir.resolve("push"), VectorFiles.dir.resolve("tabs"))) {
            val files = folder.listFiles { file -> file.isFile && file.name.endsWith(".json") }.orEmpty()
            for (file in files) {
                val path = file.relativeTo(VectorFiles.dir).path
                assertTrue("$path has no row in SOURCES.md", path in listed)
            }
        }
    }

    @Test
    fun theRowsAreReadAsWritten() {
        val text = """
            | File | Source | Tag | SHA-256 |
            |---|---|---|---|
            | `a.json` | `x/y`: `a.json` | `v1` (`abc`) | `${"0".repeat(64)}` |
            | `b.json` | `x/y`: `b.json` | `v1` (`abc`) | `${"f".repeat(64)}` |
        """.trimIndent()
        assertEquals(listOf(Row("a.json", "0".repeat(64)), Row("b.json", "f".repeat(64))), rows(text))
    }

    @Test(expected = IllegalStateException::class)
    fun aRowWithoutAHashIsAnError() {
        rows("| `a.json` | `x/y`: `a.json` | `v1` | `not a hash` |")
    }

    companion object {
        private val CODE = Regex("^`([^`]+)`$")
        private val SHA256 = Regex("^[0-9a-f]{64}$")

        /** The table rows of SOURCES.md: the first cell is the file, the last its SHA-256, both in backticks. */
        fun rows(text: String): List<Row> = text.lines()
            .map { it.trim() }
            .filter { it.startsWith("| `") }
            .map { line ->
                val cells = line.trim('|').split('|').map { it.trim() }
                val file = CODE.find(cells.first())?.groupValues?.get(1)
                val sha256 = CODE.find(cells.last())?.groupValues?.get(1)
                check(file != null && sha256 != null && SHA256.matches(sha256)) { "a malformed row: $line" }
                Row(file, sha256)
            }
    }
}
