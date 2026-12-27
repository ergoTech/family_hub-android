package familyhub.vectors.tabs

import familyhub.hubkit.tabs.TabIcons
import familyhub.hubkit.tabs.TabTint
import familyhub.vectors.VectorFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The tab icons of `TabIcons` equal the contract's (`fh:docs/snippets/tab-icons.json`, family-hub v1.22.0; the iPhone's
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
    fun theFileTypesHaveTheTintsOfTheContract() {
        fun rgb(tint: JsonObject, theme: String): Int = tint.getValue(theme).jsonPrimitive.content.removePrefix("#").toInt(16)
        val tints = icons.mapValues { it.value.jsonObject["tint"]?.jsonObject }.filterValues { it != null }
            .mapValues { TabTint(rgb(it.value!!, "light"), rgb(it.value!!, "dark")) }
        assertEquals(9, tints.size)
        assertEquals(tints, TabIcons.tints)
    }

    @Test
    fun anUnknownNameHasNoIcon() {
        assertEquals("GraduationCap", TabIcons.lucide("school"))
        assertEquals(null, TabIcons.lucide("rocket"))
    }
}
