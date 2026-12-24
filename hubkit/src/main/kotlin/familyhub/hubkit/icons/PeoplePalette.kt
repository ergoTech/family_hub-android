package familyhub.hubkit.icons

import familyhub.hubkit.tabs.graphemes
import java.util.Locale

/**
 * One colour of [PeoplePalette], each value `0xRRGGBB`. A person's circle is [lightRgb] in the light appearance and
 * [darkSolidRgb] in the dark one, with a white initial; a monogram keeps [lightRgb] and [darkRgb], tinted.
 */
data class PeopleColor(val name: String, val lightRgb: Int, val darkRgb: Int, val darkSolidRgb: Int)

/**
 * The colours of the family's people, the same on the web, on the iPhone and here (`contract.PeoplePalette`,
 * `fh:pkg/contract/people.go`; `fh:docs/CONTRACT.md`, "People on a row"; family-hub v1.16.0). A person's colour is the
 * index the hub sets for them, else chosen by their id. `vectors/people-palette.json` pins the values.
 */
object PeoplePalette {
    val entries: List<PeopleColor> = listOf(
        PeopleColor("blue", 0x007AFF, 0x0A84FF, 0x2F6FC4),
        PeopleColor("purple", 0xAF52DE, 0xBF5AF2, 0x7F57AD),
        PeopleColor("orange", 0xFF9500, 0xFF9F0A, 0xC7862E),
        PeopleColor("pink", 0xFF2D55, 0xFF375F, 0xC24E68),
        PeopleColor("teal", 0x30B0C7, 0x40C8E0, 0x2A8698),
        PeopleColor("green", 0x34C759, 0x30D158, 0x3E9E5C),
        PeopleColor("indigo", 0x5856D6, 0x5E5CE6, 0x5B5AB8),
        PeopleColor("brown", 0xA2845E, 0xAC8E68, 0x8C7458),
    )

    /** The order in which the hub hands [entries] to a family's people, the creator first (`contract.FamilyColorOrder`). */
    val familyOrder: List<Int> = listOf(1, 4, 2, 3, 5, 0, 6, 7)

    private const val OFFSET_BASIS = 0x811C9DC5L
    private const val PRIME = 0x01000193L
    private const val MASK = 0xFFFFFFFFL

    /**
     * FNV-1a (32 bit) over the id's UTF-8 bytes; the result is the unsigned value, `0..2³²-1`. Not
     * [TilePalette.fnv1a], which hashes UTF-16 code units as the web's tiles do.
     */
    fun fnv1a(id: String): Long {
        var h = OFFSET_BASIS
        for (byte in id.encodeToByteArray()) {
            h = h xor (byte.toLong() and 0xFF)
            h = (h * PRIME) and MASK
        }
        return h
    }

    /** The index into [entries] of the person [id]: the hub's [hubColor] when it is one of them, else the id's hash. */
    fun index(id: String, hubColor: Int? = null): Int =
        hubColor?.takeIf { it in entries.indices } ?: (fnv1a(id) % entries.size).toInt()

    /** The letter in a person's circle: the first character of [initial], else of [name] upper-cased; «?» for neither. */
    fun initial(initial: String?, name: String): String =
        initial?.let { graphemes(it).firstOrNull() } ?: graphemes(name).firstOrNull()?.uppercase(Locale.ROOT) ?: "?"

    /** The colour of the person [id], by the rule of [index]. */
    fun color(id: String, hubColor: Int? = null): PeopleColor = entries[index(id, hubColor)]
}
