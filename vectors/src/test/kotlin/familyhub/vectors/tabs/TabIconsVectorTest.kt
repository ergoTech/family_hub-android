package familyhub.vectors.tabs

import familyhub.hubkit.tabs.TabIcons
import familyhub.vectors.VectorFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The tab icons of `TabIcons` equal the contract's (`fh:docs/snippets/tab-icons.json`, family-hub v1.17.1; the iPhone's
 * `theIconMapEqualsTheContracts`): the same names, and the lucide icon the contract gives each. The copy is pinned by its
 * SHA-256 in `SOURCES.md`.
 */
class TabIconsVectorTest {
    private val icons: JsonObject =
        Json.parseToJsonElement(VectorFiles.dir.resolve("tabs/tab-icons.json").readText()).jsonObject.getValue("icons").jsonObject

    @Test
    fun theIconMapEqualsTheContracts() {
        val contract = icons.mapValues { it.value.jsonObject.getValue("lucide").jsonPrimitive.content }
        assertEquals(contract, TabIcons.lucide)
        assertEquals(icons.keys.sorted(), TabIcons.names)
    }

    @Test
    fun theStatusIconsAreTheContracts() {
        val status = icons.filterValues { it.jsonObject["status"]?.jsonPrimitive?.content == "true" }.keys
        assertEquals(status, TabIcons.statusNames)
        assertEquals(false, TabIcons.isStatus("reset"))
    }

    @Test
    fun anUnknownNameHasNoIcon() {
        assertEquals("GraduationCap", TabIcons.lucide("school"))
        assertEquals(null, TabIcons.lucide("rocket"))
    }
}
