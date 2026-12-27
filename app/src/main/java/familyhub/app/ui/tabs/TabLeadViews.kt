package familyhub.app.ui.tabs

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.model.TabScreen
import familyhub.app.theme.FamilyHubTheme
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.tabs.TabLead
import familyhub.hubkit.tabs.TabTone

// The leading slot of a module's rows and the tile of a row's page (`fh:docs/CONTRACT.md`, "Leads";
// `fh:ios/FamilyHub/UI/ModuleTabs/TabLeadViews.swift`, family-hub v1.22.0): an emoji or an object symbol on a neutral
// tile (a file type in its own colour), a monogram on a tile of its palette colour, or a status symbol bare and filled. All of it is decoration: the row's
// title names it, so a screen reader gets none of it.

/** The most a tile, a circle or a symbol grows with the text: beyond it the words need the room. */
private const val TILE_SCALE = 1.5f

/** [this] grown with the text size, up to [TILE_SCALE]. */
@Composable
@ReadOnlyComposable
internal fun Dp.scaled(): Dp = this * LocalDensity.current.fontScale.coerceIn(1f, TILE_SCALE)

/** The tone's colour of words and symbols: neutral is the secondary label, accent the app's accent. */
@Composable
@ReadOnlyComposable
internal fun TabTone.color(): Color = when (this) {
    TabTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
    TabTone.Accent -> MaterialTheme.colorScheme.primary
    TabTone.Success -> FamilyHubTheme.colors.successText
    TabTone.Warning -> FamilyHubTheme.colors.warningText
    TabTone.Danger -> FamilyHubTheme.colors.dangerText
}

/** The leading column of a section, as wide as the widest thing its rows draw there, so that the titles align. */
enum class LeadColumn(val side: Dp) {
    /** Emoji tiles. */
    Emoji(40.dp),

    /** Symbols and monograms. */
    Lead(32.dp),
    ;

    companion object {
        /** Null when no row of [section] has a lead or an emoji. */
        fun of(section: TabScreen.Section): LeadColumn? = when {
            section.rows.any { it.lead == null && it.emoji != null } -> Emoji
            section.rows.any { it.lead != null } -> Lead
            else -> null
        }
    }
}

/** What a row draws in the [column]: its lead, else its emoji, else an empty slot of the column's width. */
@Composable
internal fun RowLead(row: TabScreen.Row, column: LeadColumn) {
    Box(Modifier.width(column.side.scaled()), contentAlignment = Alignment.Center) {
        when {
            row.lead != null -> LeadTile(row.lead, row.id, LeadColumn.Lead.side.scaled())
            row.emoji != null -> EmojiTile(row.emoji, LeadColumn.Emoji.side.scaled())
        }
    }
}

@Composable
internal fun EmojiTile(emoji: String, side: Dp) = Tile(side, FamilyHubTheme.colors.surface3) { TileText(emoji, side * 0.6f) }

/**
 * [lead] at [side]. A monogram without a key takes its colour from [rowId]. [onTile] puts a status symbol on the neutral
 * tile too, as a page's header has it.
 */
@Composable
internal fun LeadTile(lead: TabLead.Drawable, rowId: String, side: Dp, onTile: Boolean = false) {
    val neutral = FamilyHubTheme.colors.surface3
    when (lead) {
        is TabLead.Drawable.Monogram -> {
            val dark = FamilyHubTheme.colors.isDark
            val entry = PeoplePalette.color(lead.key ?: rowId)
            val tint = Color(0xFF000000 or (if (dark) entry.darkRgb else entry.lightRgb).toLong())
            Tile(side, tint.copy(alpha = if (dark) 0.22f else 0.16f)) { TileText(lead.text, side * 0.5f, tint) }
        }
        is TabLead.Drawable.Symbol -> when {
            lead.status && onTile -> Tile(side, neutral) { StatusSymbol(lead.name, lead.tone.color(), side * 0.6f) }
            lead.status -> StatusSymbol(lead.name, lead.tone.color(), side * 0.77f)
            else -> SymbolTile(lead.name, lead.tone.color(), side)
        }
        is TabLead.Drawable.Tinted -> {
            val tint = if (FamilyHubTheme.colors.isDark) lead.tint.dark else lead.tint.light
            SymbolTile(lead.name, Color(0xFF000000 or tint.toLong()), side)
        }
    }
}

@Composable
private fun SymbolTile(name: String, color: Color, side: Dp) = Tile(side, FamilyHubTheme.colors.surface3) {
    Icon(painterResource(TabIconRes.orNeutral(name)), contentDescription = null, modifier = Modifier.size(side * 0.6f), tint = color)
}

@Composable
private fun Tile(side: Dp, fill: Color, content: @Composable () -> Unit) {
    Box(
        Modifier.size(side).clip(RoundedCornerShape(side * 0.25f)).background(fill).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Letters or an emoji as tall as the tile allows: the tile has grown with the text already. */
@Composable
private fun TileText(text: String, size: Dp, color: Color = Color.Unspecified) {
    val fontSize = with(LocalDensity.current) { size.toSp() }
    Text(text, color = color, fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
}

/**
 * A status symbol filled in [color] with its glyph cut out: the shapes the web draws (`StatusGlyph` of
 * `fh:web/src/components/ui/lead.tsx`), as the tab icons themselves are outlines.
 */
@Composable
internal fun StatusSymbol(name: String, color: Color, side: Dp) {
    val shape = remember(name) { STATUS_SHAPES[name]?.let { PathParser().parsePathString(it).toPath() } }
    val glyph = remember(name) { PathParser().parsePathString(STATUS_GLYPHS[name] ?: DANGER_GLYPH).toPath() }
    Canvas(
        Modifier.size(side).graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.clearAndSetSemantics { },
    ) {
        scale(size.width / GRID, pivot = Offset.Zero) {
            if (shape != null) {
                drawPath(shape, color)
            } else {
                drawCircle(color, radius = 10.4f, center = Offset(GRID / 2, GRID / 2))
            }
            drawPath(
                glyph, Color.Black,
                style = Stroke(width = 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                blendMode = BlendMode.Clear,
            )
        }
    }
}

/** The side of the grid the paths below are drawn on. */
private const val GRID = 24f

/** The filled shape of a status that is not a circle. */
private val STATUS_SHAPES = mapOf(
    "attention" to "M12 2.6c.65 0 1.3.35 1.65 1l8.05 14.2c.75 1.3-.2 2.9-1.65 2.9H3.95c-1.45 0-2.4-1.6-1.65-2.9L10.35 3.6c.35-.65 1-1 1.65-1z",
)

/** The sign of an attention card in the danger tone, a circle with an exclamation mark: not an icon a module can name. */
internal const val DANGER_SIGN = "danger"
private const val DANGER_GLYPH = "M12 7v6M12 16.8v.1"

/** What is cut out of the shape, for every name of `TabIcons.statusNames`. */
internal val STATUS_GLYPHS = mapOf(
    "done" to "M7.4 12.4l3.2 3.2 6-6.6",
    "failed" to "M8.6 8.6l6.8 6.8M15.4 8.6l-6.8 6.8",
    "skipped" to "M7.6 12h8.8",
    "attention" to "M12 8.8v5M12 17.2v.1",
    "waiting" to "M8.8 7.2h6.4M8.8 16.8h6.4M9.2 7.2c0 3.2 2.8 3.4 2.8 4.8s-2.8 1.6-2.8 4.8M14.8 7.2c0 3.2-2.8 3.4-2.8 4.8s2.8 1.6 2.8 4.8",
)
