package familyhub.vectors

import familyhub.hubkit.icons.PeopleColor
import familyhub.hubkit.icons.PeoplePalette
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `PeoplePalette` of `:hubkit` equals the contract's (`fh:docs/snippets/people-palette.json`, family-hub v1.17.1): the
 * colours, the family order and the id cases. The copy is pinned by its SHA-256 in `SOURCES.md`.
 */
class PeoplePaletteVectorTest {
    private val vector: JsonObject =
        Json.parseToJsonElement(VectorFiles.dir.resolve("people-palette.json").readText()).jsonObject

    @Test
    fun theColoursEqualTheContracts() {
        val contract = vector.getValue("palette").jsonArray.map { it.jsonObject }.map {
            PeopleColor(it.text("name"), it.rgb("light"), it.rgb("dark"), it.rgb("dark_solid"))
        }
        assertEquals(contract, PeoplePalette.entries)
    }

    @Test
    fun theFamilyOrderEqualsTheContracts() {
        assertEquals(vector.getValue("family_order").jsonArray.map { it.jsonPrimitive.int }, PeoplePalette.familyOrder)
    }

    @Test
    fun theIdsHashAndIndexAsTheContractSays() {
        val cases = vector.getValue("vectors").jsonArray.map { it.jsonObject }
        assertEquals(6, cases.size)
        for (case in cases) {
            val id = case.text("id")
            assertEquals("fnv1a32 of $id", case.text("fnv1a32").removePrefix("0x").toLong(16), PeoplePalette.fnv1a(id))
            assertEquals("index of $id", case.getValue("index").jsonPrimitive.int, PeoplePalette.index(id))
        }
    }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content

    /** `"#RRGGBB"` as `0xRRGGBB`. */
    private fun JsonObject.rgb(key: String): Int = text(key).removePrefix("#").toInt(16)
}
