package familyhub.hubkit.icons

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `tileColoursMatchTheWeb` and `thePaletteValues` of `IconTests.swift`
 * (`fh:ios/HubKit/Tests/HubKitTests/Icons/IconTests.swift`, family-hub v1.11.0): the hashes are those the web's own
 * `tileColor` (`ui/src/lib/tiles.ts`) computed in Node.
 */
class TilePaletteTest {
    private val cases: List<Triple<String, Long, TileColor>> = listOf(
        Triple("school", 2_672_925_897, TileColor.Indigo), Triple("photos", 3_767_043_248, TileColor.Blue),
        Triple("hello", 1_335_831_723, TileColor.Pink), Triple("notes", 2_206_293_706, TileColor.Purple),
        Triple("weather", 910_182_291, TileColor.Pink), Triple("librus", 4_195_337_642, TileColor.Purple),
        Triple("kinder", 3_107_557_088, TileColor.Blue), Triple("monobank", 3_193_402_860, TileColor.Orange),
        Triple("reminders", 557_447_092, TileColor.Orange), Triple("telegram", 3_882_847_574, TileColor.Green),
        Triple("per_alice", 3_381_459_515, TileColor.Pink), Triple("per_bob", 1_422_383_936, TileColor.Blue),
        Triple("acc_family", 3_566_054_679, TileColor.Gray), Triple("acc_kowalscy", 1_040_926_668, TileColor.Orange),
        Triple("acc_nowak", 3_196_848_393, TileColor.Indigo), Triple("", 2_166_136_261, TileColor.Teal),
        Triple("Ä", 1_091_250_323, TileColor.Pink), Triple("семья", 2_072_526_700, TileColor.Orange),
        Triple("家族", 111_697_330, TileColor.Purple), Triple("👨‍👩‍👧", 4_192_660_920, TileColor.Blue),
        Triple("a-very-long-module-id-with-dashes-123", 1_425_963_052, TileColor.Orange),
    )

    @Test
    fun tileColoursMatchTheWeb() {
        for ((id, hash, color) in cases) {
            assertEquals("fnv1a of \"$id\"", hash, TilePalette.fnv1a(id))
            assertEquals("colour of \"$id\"", color, TilePalette.color(id))
        }
    }

    @Test
    fun theHashIsOverUtf16CodeUnitsNotCodePointsOrBytes() {
        // "👨‍👩‍👧" is surrogate pairs and joiners: the code units are what the web's `charCodeAt` reads.
        assertEquals(4_192_660_920L, TilePalette.fnv1a("👨‍👩‍👧"))
        // The offset basis is the hash of nothing.
        assertEquals(0x811C9DC5L, TilePalette.fnv1a(""))
    }

    @Test
    fun thePaletteValues() {
        assertEquals(
            listOf("blue", "indigo", "purple", "pink", "orange", "teal", "green", "gray"),
            TilePalette.order.map { it.wire },
        )
        assertEquals(0x0A84FF, TileColor.Blue.lightRgb)
        assertEquals(0x0A84FF, TileColor.Blue.darkRgb)
        assertEquals(0x8E8E93, TileColor.Gray.lightRgb)
        assertEquals(8, TileColor.entries.map { it.lightRgb }.toSet().size)
        assertEquals(TileColor.entries.toList().sortedBy { it.ordinal }, TilePalette.order)
    }
}
