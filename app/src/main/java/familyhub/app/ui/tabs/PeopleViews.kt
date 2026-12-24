package familyhub.app.ui.tabs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.circle
import familyhub.app.ui.ownDirection
import familyhub.app.ui.readableLines
import familyhub.hubkit.icons.PeoplePalette
import familyhub.hubkit.tabs.TabPerson
import java.text.NumberFormat

// People on a row and on a page (`fh:docs/CONTRACT.md`, "People on a row"; `fh:ios/FamilyHub/UI/ModuleTabs/PeopleViews.swift`,
// family-hub v1.17.1): a circle in the person's colour with their white initial, then the name. The colour is the hub's,
// else the one of the id, so a person has one colour on every screen.

/** From this many people on, a row shows circles and a count in place of the names. */
private const val COUNTED_FROM = 3

/** The circle: [colorIndex] of the palette, the [initial] in white. */
@Composable
internal fun PersonCircle(initial: String, colorIndex: Int, side: Dp, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(side)
            .clip(CircleShape)
            .background(PeoplePalette.entries[colorIndex].circle(FamilyHubTheme.colors.isDark))
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        val fontSize = with(LocalDensity.current) { (side * 0.55f).toSp() }
        Text(initial, color = Color.White, fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * A row's people: one or two chips with their names; three and more, the first circles overlapped and the count. A screen
 * reader hears «For» and every name.
 */
@Composable
internal fun PeopleChips(people: List<TabPerson>) {
    val locale = LocalConfiguration.current.locales[0]
    val names = remember(people, locale) { android.icu.text.ListFormatter.getInstance(locale).format(people.map { it.name }) }
    val spoken = stringResource(R.string.ios_tabs_row_for, names)
    Row(
        Modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (people.size < COUNTED_FROM) {
            people.forEach { person ->
                Chip(person.name, CIRCLE, MaterialTheme.typography.labelMedium, Modifier.weight(1f, fill = false)) {
                    PersonCircle(person.displayInitial, person.colorIndex, CIRCLE.scaled())
                }
            }
        } else {
            val count = NumberFormat.getIntegerInstance(locale).format(people.size)
            Chip("$count ${stringResource(R.string.ios_tabs_people_word)}", CIRCLE, MaterialTheme.typography.labelMedium) {
                Row(horizontalArrangement = Arrangement.spacedBy((-5).dp)) {
                    people.take(COUNTED_FROM).forEach { person ->
                        // The ring in the chip's colour keeps the overlapped circles apart.
                        PersonCircle(
                            person.displayInitial, person.colorIndex, CIRCLE.scaled(),
                            Modifier.border(1.5.dp, FamilyHubTheme.colors.surface3, CircleShape),
                        )
                    }
                }
            }
        }
    }
}

/** A person of a page's people card: a larger chip that a screen reader names. */
@Composable
internal fun LargePersonChip(person: TabPerson) {
    Chip(person.name, LARGE_CIRCLE, MaterialTheme.typography.bodyMedium, Modifier.semantics(mergeDescendants = true) { }) {
        PersonCircle(person.displayInitial, person.colorIndex, LARGE_CIRCLE.scaled())
    }
}

@Composable
private fun Chip(name: String, circle: Dp, style: TextStyle, modifier: Modifier = Modifier, leading: @Composable () -> Unit) {
    Row(
        modifier
            .background(FamilyHubTheme.colors.surface3, CircleShape)
            .padding(start = circle / 10, top = circle / 10, bottom = circle / 10, end = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(circle / 4),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading()
        Text(name, style = style.ownDirection(), maxLines = readableLines(1), overflow = TextOverflow.Ellipsis)
    }
}

private val CIRCLE = 20.dp
private val LARGE_CIRCLE = 28.dp
