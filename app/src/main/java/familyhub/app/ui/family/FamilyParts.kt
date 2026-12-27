package familyhub.app.ui.family

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.isLargeText
import familyhub.app.ui.onboarding.errorText
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.icons.PeopleColor
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.icons.TileColor

// The small parts of the Family tab's screens: tiles, avatars, sections and rows
// (`fh:ios/FamilyHub/UI/Family/FamilyParts.swift`, family-hub v1.11.0).

/** A tile colour of the web's palette (the same in light and dark). */
fun TileColor.color(): Color = Color(0xFF000000 or lightRgb.toLong())

/** A symbol on a coloured rounded square, the way the iPhone's Settings draws it (IA `IconTile`). */
@Composable
fun IconTile(@DrawableRes icon: Int, color: Color, modifier: Modifier = Modifier, size: Dp = 32.dp) {
    Box(
        modifier.size(size).clip(RoundedCornerShape(size * 0.23f)).background(color),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(size * 0.6f), tint = Color.White)
    }
}

/** The fill of a person's circle, under a white initial: `light`, or in the dark theme the muted `dark_solid`. */
fun PeopleColor.circle(darkTheme: Boolean): Color = Color(0xFF000000 or (if (darkTheme) darkSolidRgb else lightRgb).toLong())

/**
 * A person's initials on their colour (`AvatarView`, family-hub v1.16.0): [colorIndex] is the hub's `people_colors`
 * entry; without one the colour follows the id (`fh:docs/CONTRACT.md`, "People on a row").
 */
@Composable
fun AvatarTile(id: String, name: String, colorIndex: Int?, modifier: Modifier = Modifier, size: Dp = 32.dp) {
    val fill = PeoplePalette.color(id, colorIndex).circle(FamilyHubTheme.colors.isDark)
    Box(
        modifier.size(size).clip(CircleShape).background(fill).clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val fontSize = with(LocalDensity.current) { (size * 0.4f).toSp() }
        Text(initials(name), color = Color.White, fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.SemiBold)
    }
}

/** The first letters of the first two words, in capitals; «?» for no name. */
fun initials(name: String): String =
    name.split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }

/**
 * A group of rows on a card, with its header above and its footnote under it.
 *
 * @param headerAction a button at the end of the header's line.
 */
@Composable
fun Section(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    headerAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        val title = @Composable { padding: Modifier ->
            if (header != null) {
                Text(
                    header,
                    modifier = padding.semantics { heading() },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        if (headerAction != null) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { title(Modifier) }
                headerAction()
            }
        } else if (header != null) {
            title(Modifier.padding(start = 16.dp, top = 16.dp, bottom = 8.dp))
        } else {
            Box(Modifier.height(12.dp))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(FamilyHubTheme.colors.surface1), content = content)
        if (footer != null) {
            Text(
                footer,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** A row of a section: a tile, the title and a [value] on the right (a count, a name), a chevron when it opens a page. */
@Composable
fun TileRow(
    @DrawableRes icon: Int,
    color: Color,
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    titleColor: Color = Color.Unspecified,
    chevron: Boolean = true,
    onClick: () -> Unit,
) {
    AdaptiveListItem(
        headlineContent = { Text(title, color = titleColor) },
        modifier = modifier.clickable(role = Role.Button, onClick = onClick),
        leadingContent = { IconTile(icon, color) },
        trailingContent = if (value == null && (!chevron || isLargeText())) null else {
            { Trailing(value, chevron) }
        },
    )
}

/** A row's right end: its [value], then the chevron. */
@Composable
fun Trailing(value: String?, chevron: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (chevron) Chevron()
    }
}

/** The «›» of a row that opens a page; the stacked rows of the large sizes leave it out (the row stays a button). */
@Composable
fun Chevron() {
    if (isLargeText()) return
    Icon(
        painterResource(R.drawable.ic_chevron_right),
        contentDescription = null,
        modifier = Modifier.padding(start = 4.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** A short error in a list (`CompactError`): what went wrong, and «Retry». */
@Composable
fun CompactError(error: Throwable, retry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.warningText)
            // A module's refusal to open its form is its own sentence for the person (`ErrorWords.text` on iOS).
            Text(
                (error as? HubError)?.refusal ?: errorText((error as? HubError)?.code ?: HubErrorCode.Internal),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Button(onClick = retry) { Text(stringResource(R.string.offline_retry)) }
    }
}

/** What the people list draws while nothing is read yet: three quiet rows. */
@Composable
fun PlaceholderRows(modifier: Modifier = Modifier) {
    val loading = stringResource(R.string.ios_loading)
    Column(modifier.fillMaxWidth().padding(vertical = 4.dp).clearAndSetSemantics { contentDescription = loading }) {
        repeat(3) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(32.dp).clip(CircleShape).background(FamilyHubTheme.colors.surface3))
                Column(Modifier.padding(start = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(140.dp).height(14.dp).clip(RoundedCornerShape(4.dp)).background(FamilyHubTheme.colors.surface3))
                    Box(Modifier.width(90.dp).height(10.dp).clip(RoundedCornerShape(4.dp)).background(FamilyHubTheme.colors.surface3))
                }
            }
        }
    }
}

/** A list row with two lines, as the people and invites have. */
@Composable
fun TwoLineRow(
    title: String,
    subtitle: String,
    leading: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    chevron: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    AdaptiveListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        modifier = if (onClick != null) modifier.clickable(role = Role.Button, onClick = onClick) else modifier,
        leadingContent = leading,
        trailingContent = if (chevron) {
            { Chevron() }
        } else {
            null
        },
    )
}
