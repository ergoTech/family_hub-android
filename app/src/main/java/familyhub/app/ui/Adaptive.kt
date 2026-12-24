package familyhub.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

// Layout parts that keep the screens readable at large font sizes and in right-to-left languages
// (`fh:ios/FamilyHub/UI/Common/AdaptiveLayout.swift`, family-hub v1.16.0).

/**
 * From this font scale on rows stack their trailing part and pairs of buttons go one under another. iOS does it from its
 * accessibility sizes of Dynamic Type, about 1.6 times the body text; Android's slider steps 1.3, 1.5, 1.8, 2.0.
 */
private const val LARGE_TEXT_SCALE = 1.5f

/** The most the words of the system's kind of bar grow: the tab bar, the app bar and the banners over the content. */
const val BAR_TEXT_SCALE = 1.3f

@Composable
@ReadOnlyComposable
fun isLargeText(): Boolean = LocalDensity.current.fontScale >= LARGE_TEXT_SCALE

/** [lines] at most, and as many as it takes at the large sizes, so nothing is cut off there (`readableLineLimit`). */
@Composable
@ReadOnlyComposable
fun readableLines(lines: Int): Int = if (isLargeText()) Int.MAX_VALUE else lines

/**
 * The words inside stop growing at [max] and wrap, so the content keeps most of the screen (iOS's `pinnedBottomBar`, and
 * what its own tab and navigation bars do).
 */
@Composable
fun CappedText(max: Float = BAR_TEXT_SCALE, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    if (density.fontScale <= max) {
        content()
    } else {
        CompositionLocalProvider(LocalDensity provides Density(density.density, max), content = content)
    }
}

/**
 * An app bar's title. At the large sizes a title that does not fit on one line takes two in the smaller style, which is
 * what the bar's height holds.
 */
@Composable
fun BarTitle(text: String) {
    val large = isLargeText()
    var wraps by remember(text, large) { mutableStateOf(false) }
    CappedText {
        Text(
            text,
            modifier = Modifier.semantics { heading() },
            style = if (wraps) MaterialTheme.typography.titleMedium else LocalTextStyle.current,
            maxLines = if (wraps) 2 else 1,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (large && !wraps && it.hasVisualOverflow) wraps = true },
        )
    }
}

/**
 * A list row whose trailing words or button move under the texts at the large sizes, so the texts get the row's width
 * (the `AdaptiveHStack` of iOS). A switch or a check box stays at the end: it does not grow with the text.
 */
@Composable
fun AdaptiveListItem(
    headlineContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    supportingContent: (@Composable () -> Unit)? = null,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val stacked = isLargeText() && trailingContent != null
    ListItem(
        headlineContent = headlineContent,
        modifier = modifier.semantics(mergeDescendants = true) {},
        supportingContent = if (stacked) {
            {
                Column {
                    supportingContent?.invoke()
                    trailingContent()
                }
            }
        } else {
            supportingContent
        },
        leadingContent = leadingContent,
        trailingContent = if (stacked) null else trailingContent,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/**
 * [degrees] for turning a mirrored chevron: right to left it points the other way, so the turn that takes it down or up
 * goes the other way too.
 */
@Composable
@ReadOnlyComposable
fun turned(degrees: Float): Float = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -degrees else degrees

/** A dialog's message: it scrolls when large text does not fit, instead of being cut. */
@Composable
fun DialogText(text: String) {
    Text(text, modifier = Modifier.verticalScroll(rememberScrollState()))
}

/**
 * For words a module or a person wrote: their own letters set the direction, so an English line in an Arabic app still
 * reads left to right.
 */
fun TextStyle.ownDirection(): TextStyle = copy(textDirection = TextDirection.Content)

/**
 * The side a row of the app starts from, for a text next to its tile that follows its [ownDirection]: from its own side,
 * two lines of English in an Arabic app would stand away from the tile.
 */
@Composable
@ReadOnlyComposable
fun rowStart(): TextAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left

/**
 * For what a machine reads, such as a chat id, a token or a repository pattern: right to left would move a leading «-»
 * or a trailing «*» to the other end.
 */
fun TextStyle.leftToRight(): TextStyle = copy(textDirection = TextDirection.Ltr)
