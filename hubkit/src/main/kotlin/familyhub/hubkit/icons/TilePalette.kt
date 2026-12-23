package familyhub.hubkit.icons

/**
 * A tile colour: the iOS Settings palette the web uses for modules without an icon and for families (the
 * gatekeeper UI's `ui/src/lib/tiles.ts` and `ui/src/styles/tokens.css`;
 * `fh:ios/HubKit/Sources/HubKit/Icons/TilePalette.swift`, family-hub v1.11.0).
 */
enum class TileColor(
    val wire: String,
    /** The colour as `0xRRGGBB` in light appearance. */
    val lightRgb: Int,
    /** The colour as `0xRRGGBB` in dark appearance (the web uses the same values in both). */
    val darkRgb: Int,
) {
    Blue("blue", 0x0A84FF, 0x0A84FF),
    Indigo("indigo", 0x5E5CE6, 0x5E5CE6),
    Purple("purple", 0xBF5AF2, 0xBF5AF2),
    Pink("pink", 0xFF375F, 0xFF375F),
    Orange("orange", 0xFF9F0A, 0xFF9F0A),
    Teal("teal", 0x40C8E0, 0x40C8E0),
    Green("green", 0x30D158, 0x30D158),
    Gray("gray", 0x8E8E93, 0x8E8E93),
}

/** The web's stable pick of a tile colour for any id. People take their colour from [PeoplePalette] instead. */
object TilePalette {
    /** The palette in the web's order: the hash picks by index. */
    val order: List<TileColor> = listOf(
        TileColor.Blue, TileColor.Indigo, TileColor.Purple, TileColor.Pink,
        TileColor.Orange, TileColor.Teal, TileColor.Green, TileColor.Gray,
    )

    private const val OFFSET_BASIS = 0x811C9DC5L
    private const val PRIME = 0x01000193L
    private const val MASK = 0xFFFFFFFFL

    /**
     * FNV-1a (32 bit) over the id's UTF-16 code units, as the web's `charCodeAt` loop computes it; the result is the
     * unsigned value, `0..2³²-1`. A Kotlin `String` is UTF-16, so its `Char`s are those units.
     */
    fun fnv1a(id: String): Long {
        var h = OFFSET_BASIS
        for (unit in id) {
            h = h xor unit.code.toLong()
            h = (h * PRIME) and MASK
        }
        return h
    }

    /** The index into [order] for [id]. */
    fun index(id: String): Int = (fnv1a(id) % order.size).toInt()

    /** The tile colour for [id] (a module without an icon, a family). */
    fun color(id: String): TileColor = order[index(id)]
}
