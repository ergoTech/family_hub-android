package familyhub.app.ui.onboarding

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.InputProblem
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.theme.accentFilledButtonColors
import familyhub.app.ui.CappedText
import familyhub.app.ui.readableLines

/** The widest an onboarding column grows on a big screen (`OnboardingPage`). */
private val ColumnMaxWidth = 420.dp

/** The most the words of the buttons pinned under an onboarding screen grow (`pinnedBottomBar`). */
private const val PINNED_TEXT_SCALE = 1.5f

/**
 * An onboarding screen's column: the content centred and scrolling, the buttons in a bar above the safe area
 * (`OnboardingPage`).
 */
@Composable
fun OnboardingPage(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
    buttons: @Composable ColumnScope.() -> Unit,
) {
    Column(modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        // A short content sits in the middle; a tall one scrolls.
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val minHeight = maxHeight
            Column(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .widthIn(max = ColumnMaxWidth)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = minHeight)
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = content,
            )
        }
        CappedText(max = PINNED_TEXT_SCALE) {
            Column(
                modifier = Modifier.widthIn(max = ColumnMaxWidth).fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                content = buttons,
            )
        }
    }
}

/** A title and a text of an onboarding screen (`OnboardingHeading`). */
@Composable
fun OnboardingHeading(title: String, text: String? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            title,
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        if (text != null) {
            Text(
                text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * An icon in a soft glow (`HaloIcon`): the web's `--halo-mix`, 34 % in the dark theme and 22 % in the light one. The
 * app has no launcher icon yet, so the welcome screen's glyph is a stand-in.
 */
@Composable
fun HaloIcon(size: Dp, @DrawableRes icon: Int, tint: Color? = null) {
    val glow = tint ?: FamilyHubTheme.colors.accent
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val mix = if (dark) 0.34f else 0.22f
    Box(Modifier.size(size * 1.6f), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size * 2.2f)
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glow.copy(alpha = mix), glow.copy(alpha = 0f)),
                            center = Offset(this.size.width / 2, this.size.height / 2),
                            radius = this.size.minDimension / 2,
                        ),
                    )
                },
        )
        Box(
            Modifier.size(size).clip(RoundedCornerShape(size * 0.225f)).background(tint ?: FamilyHubTheme.colors.accentFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(size * 0.5f), tint = Color.White)
        }
    }
}

/**
 * The filled button at the bottom of an onboarding screen (`PrimaryButton`). While [busy] it shows a spinner and does
 * not take taps.
 */
@Composable
fun PrimaryButton(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    enabled: Boolean = true,
    busy: Boolean = false,
) {
    Button(
        onClick = { if (!busy) onClick() },
        modifier = modifier.fillMaxWidth().heightIn(min = 52.dp),
        enabled = enabled,
        colors = accentFilledButtonColors(),
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
            Box(Modifier.size(8.dp))
        } else if (icon != null) {
            Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(20.dp))
            Box(Modifier.size(8.dp))
        }
        Text(title, style = MaterialTheme.typography.titleMedium)
    }
}

/** A red line under a screen's buttons or field: why the text was not taken. */
@Composable
fun ProblemText(problem: InputProblem, modifier: Modifier = Modifier) {
    val text = when (problem) {
        InputProblem.NotLink -> stringResource(R.string.ios_paste_not_link)
        is InputProblem.OtherHub -> stringResource(R.string.ios_paste_other_hub, problem.hub.string)
        InputProblem.AddressRefused -> stringResource(R.string.ios_address_refused)
    }
    Text(
        text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = FamilyHubTheme.colors.dangerText,
        textAlign = TextAlign.Center,
    )
}

/** The hub's address in a small monospace line (`HubAddressLine`). */
@Composable
fun HubAddressLine(origin: String, modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.ios_link_hub, origin),
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

/**
 * A hub as a row: its icon, its name, its address, a quiet [note] or a red [problem] under them (`HubRow`), and what stands
 * at its end. Its tile and texts line up with those of a list item.
 */
@Composable
fun HubRow(
    name: String,
    origin: String,
    modifier: Modifier = Modifier,
    note: String? = null,
    problem: String? = null,
    trailing: @Composable () -> Unit = {},
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(32.dp).clip(RoundedCornerShape(7.dp)).background(FamilyHubTheme.colors.accentFill),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_hub), contentDescription = null, modifier = Modifier.size(18.dp), tint = Color.White)
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(
                origin,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                // Cut in silence, a long address reads as another one.
                maxLines = readableLines(2),
                overflow = TextOverflow.Ellipsis,
            )
            note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            problem?.let {
                Text(
                    it,
                    modifier = Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
        trailing()
    }
}

/** A grey disc with an icon: the camera screen's «no access» state. */
@Composable
fun GreyCircleIcon(@DrawableRes icon: Int) {
    Box(
        Modifier.size(72.dp).clip(CircleShape).background(FamilyHubTheme.colors.surface3),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
