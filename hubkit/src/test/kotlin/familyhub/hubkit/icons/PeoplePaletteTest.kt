package familyhub.hubkit.icons

import org.junit.Assert.assertEquals
import org.junit.Test

/** The id → colour rule of `fh:pkg/contract/people_test.go` (family-hub v1.16.0). */
class PeoplePaletteTest {
    private val cases: List<Triple<String, Long, Int>> = listOf(
        Triple("alice", 0x872213e7, 7),
        Triple("bella", 0xac4d2e1b, 3),
        Triple("carlos", 0x34c306e1, 1),
        Triple("dana", 0xdca902eb, 3),
        Triple("p_01HZX3", 0x909ced88, 0),
        // Not ASCII: the hash is over the UTF-8 bytes, not over the chars.
        Triple("Олег", 0x33118b34, 4),
    )

    @Test
    fun theHashAndTheIndexMatchTheContract() {
        for ((id, hash, index) in cases) {
            assertEquals("fnv1a of \"$id\"", hash, PeoplePalette.fnv1a(id))
            assertEquals("index of \"$id\"", index, PeoplePalette.index(id))
        }
        assertEquals(0x811C9DC5L, PeoplePalette.fnv1a(""))
    }

    @Test
    fun theHubsColourWinsOverTheId() {
        assertEquals(1, PeoplePalette.index("alice", hubColor = 1))
        assertEquals("purple", PeoplePalette.color("alice", hubColor = 1).name)
        assertEquals("brown", PeoplePalette.color("alice").name)
    }

    @Test
    fun aColourOutsideThePaletteFallsBackToTheId() {
        assertEquals(7, PeoplePalette.index("alice", hubColor = 8))
        assertEquals(7, PeoplePalette.index("alice", hubColor = -1))
    }
}
