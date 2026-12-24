package familyhub.app.ui.services

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.ModuleIconStore
import familyhub.app.model.ServiceLook
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.color
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.icons.TilePalette

// A module's tile (IA §1.1 `ModuleTile`, the web's `components/ui/tile.tsx`), for every screen that shows a module: its
// own icon.png, rounded to the tile's radius with a hairline edge; blocks on the module's colour
// (`TilePalette.color`) for a module without an icon, or with a refused one; a plain fill tile of the same size while
// the list of icons loads (`fh:ios/FamilyHub/UI/Services/ModuleTile.swift`, family-hub v1.11.0).

/** The tile sizes of the web: 30 dp in rows, 44 dp in lists, 64 dp in headers. */
enum class TileSize(val side: Dp, val radius: Dp, val glyph: Dp) {
    Row(30.dp, 8.dp, 18.dp),
    List(44.dp, 12.dp, 26.dp),
    Header(64.dp, 16.dp, 36.dp),
}

/** A module's tile: its icon, or blocks on its colour. [dimmed] for a service that is off. */
@Composable
fun ModuleTile(hub: ActiveHub, id: String, modifier: Modifier = Modifier, size: TileSize = TileSize.List, dimmed: Boolean = false) {
    val store = remember(hub) { ModuleIconStore.of(hub) }
    val shape = RoundedCornerShape(size.radius)
    val tile = store.tile(id)
    // Reads the list once (tiles asking at the same time share the read), then this module's icon.
    LaunchedEffect(store, id, store.hashes?.get(id)) {
        store.loadList()
        store.loadIcon(id)
    }
    Box(modifier.size(size.side).alpha(if (dimmed) DIMMED else 1f).clearAndSetSemantics { }) {
        when (tile) {
            ModuleIconStore.Tile.Loading -> Box(Modifier.size(size.side).clip(shape).background(FamilyHubTheme.colors.surface3))
            is ModuleIconStore.Tile.Icon -> Image(
                bitmap = tile.image,
                contentDescription = null,
                modifier = Modifier
                    .size(size.side)
                    .clip(shape)
                    // The web's hairline edge, so a white icon keeps its shape on a white card.
                    .border(1.dp, if (isSystemInDarkTheme()) Color.White.copy(alpha = 0.15f) else Color.Black.copy(alpha = 0.1f), shape),
                contentScale = ContentScale.Crop,
            )
            ModuleIconStore.Tile.Fallback -> GlyphTile(R.drawable.ic_tab_services, TilePalette.color(id).color(), size)
        }
    }
}

/** A glyph on a tile colour: the blocks of a module without an icon (the web's `ResourceTile`). */
@Composable
private fun GlyphTile(@DrawableRes icon: Int, color: Color, size: TileSize) {
    Box(Modifier.size(size.side).clip(RoundedCornerShape(size.radius)).background(color), contentAlignment = Alignment.Center) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(size.glyph * GLYPH), tint = Color.White)
    }
}

/** The tile of the "all in one" connector: stacked layers (`BundleTile` of `fh:ios/FamilyHub/UI/Services/BundleView.swift`). */
@Composable
fun BundleTile(modifier: Modifier = Modifier, size: TileSize = TileSize.List) {
    Box(modifier.clearAndSetSemantics { }) { GlyphTile(R.drawable.ic_layers, TileColor.Purple.color(), size) }
}

/** An assistant's tile (the web's `AssistantTile`): a neutral glyph on a tile colour, no brand artwork. */
@Composable
fun AssistantTile(assistant: String, modifier: Modifier = Modifier, size: TileSize = TileSize.Row) {
    val (icon, color) = when (assistant) {
        "chatgpt" -> R.drawable.ic_chat to TileColor.Green
        "claude" -> R.drawable.ic_sparkle to TileColor.Orange
        "site" -> R.drawable.ic_globe to TileColor.Teal
        else -> R.drawable.ic_chat to TileColor.Gray
    }
    Box(modifier.clearAndSetSemantics { }) { GlyphTile(icon, color.color(), size) }
}

/** A service's status capsule (the web's `StatusPill`): a dot in the status colour and the words, on the fill. */
@Composable
fun StatusCapsule(look: ServiceLook, modifier: Modifier = Modifier) {
    val colors = FamilyHubTheme.colors
    val dot = when (look) {
        ServiceLook.Ok -> colors.successText
        ServiceLook.Setup -> colors.warningText
        ServiceLook.Down -> colors.danger
        ServiceLook.Off -> colors.gray
    }
    Row(
        modifier.clip(CircleShape).background(colors.surface3).padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
        Text(
            stringResource(look.words),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

private const val DIMMED = 0.5f
private const val GLYPH = 0.8f
