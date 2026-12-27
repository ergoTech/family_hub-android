package familyhub.app.ui.tabs

import familyhub.app.R
import familyhub.hubkit.tabs.TabIcons
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every icon of the contract's `tab-icons.json` (`fh:docs/snippets/tab-icons.json`, family-hub v1.22.0, a copy in
 * `vectors/tabs/`) has an Android resource: a vector drawable of the lucide icon the file names, which [TabIconRes]
 * hands out.
 */
class TabIconsTest {
    private val icons = Json.parseToJsonElement(File("../vectors/tabs/tab-icons.json").readText())
        .jsonObject.getValue("icons").jsonObject

    @Test
    fun theContractListsTheIconsWeKnow() {
        assertTrue("the contract lists icons", icons.isNotEmpty())
        assertEquals(icons.keys.sorted(), TabIcons.names)
        assertEquals(icons.keys, TabIconRes.drawables.keys)
    }

    @Test
    fun everyIconOfTheContractHasADrawableResource() {
        for ((name, entry) in icons) {
            val lucide = entry.jsonObject.getValue("lucide").jsonPrimitive.content
            val id = TabIconRes.of(name)
            assertNotNull("$name ($lucide) has no entry in TabIconRes", id)
            val resource = "ic_lucide_${name.replace('-', '_')}"
            // The entry is the drawable of that name, not another one (a wrong paste).
            assertEquals("$name points at another drawable", R.drawable::class.java.getField(resource).getInt(null), id)
            val file = File("src/main/res/drawable/$resource.xml")
            assertTrue("$file is missing", file.isFile)
            // The file says which lucide icon it draws: the column of the contract, not another icon.
            assertTrue("$file is not the lucide icon $lucide", file.readText().contains("lucide $lucide "))
        }
    }

    @Test
    fun anUnknownNameIsTheNeutralIcon() {
        assertEquals(null, TabIconRes.of("rocket"))
        assertEquals(R.drawable.ic_tab_module, TabIconRes.orNeutral("rocket"))
        assertEquals(R.drawable.ic_tab_module, TabIconRes.orNeutral(""))
    }
}
