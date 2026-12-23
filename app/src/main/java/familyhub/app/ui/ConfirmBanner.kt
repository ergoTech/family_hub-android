package familyhub.app.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.hubkit.confirm.PendingConfirm
import java.text.NumberFormat

/** The tag of the banner, for tests. */
const val CONFIRM_BANNER_TAG = "confirm.banner"

/**
 * The top of the shell: [ConfirmBanner] under the status bar while [pending] is not empty, and nothing, not even the
 * status bar's height, while it is (a screen's own top bar takes the inset then). The banner leaves with its last
 * entry, not empty.
 */
@Composable
fun ConfirmBannerHost(
    pending: List<PendingConfirm>,
    open: ((PendingConfirm) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    var shown by remember { mutableStateOf(pending) }
    if (pending.isNotEmpty()) shown = pending
    AnimatedVisibility(
        visible = pending.isNotEmpty(),
        modifier = modifier,
        enter = slideInVertically(tween(BANNER_MS)) { -it } + fadeIn(tween(BANNER_MS)),
        exit = slideOutVertically(tween(BANNER_MS)) { -it } + fadeOut(tween(BANNER_MS)),
    ) {
        if (shown.isNotEmpty()) {
            CappedText {
                ConfirmBanner(
                    shown,
                    open,
                    Modifier
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
    }
}

private const val BANNER_MS = 300

/**
 * The banner over the tabs while a confirmation waits for the person: the newest open one, its service and title, and
 * how many more there are (`fh:ios/FamilyHub/Confirm/ConfirmViews.swift`, `ConfirmBanner`, family-hub v1.11.0).
 * [pending] is newest first and not empty.
 *
 * @param open a tap opens the confirmation; null while nothing can answer it, and the banner only tells.
 */
@Composable
fun ConfirmBanner(
    pending: List<PendingConfirm>,
    open: ((PendingConfirm) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val first = pending.first()
    val more = pending.size - 1
    val shape = RoundedCornerShape(18.dp)
    Surface(
        modifier = modifier.testTag(CONFIRM_BANNER_TAG),
        shape = shape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .then(if (open != null) Modifier.clickable(role = Role.Button) { open(first) } else Modifier)
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp, vertical = 10.dp)
                // TalkBack reads a request that appears while the person is on the screen.
                .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_shield_check),
                contentDescription = null,
                modifier = Modifier.size(28.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(R.string.confirm_banner),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "${first.moduleLabel}: ${first.title}",
                    style = MaterialTheme.typography.bodyMedium.ownDirection(),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (more > 0) {
                Spacer(Modifier.width(8.dp))
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)) {
                    Text(
                        "+" + NumberFormat.getIntegerInstance(LocalConfiguration.current.locales[0]).format(more),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        // «+2» stays «+2» right to left.
                        style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Ltr),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (open != null) {
                Icon(
                    painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(24.dp),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.6f),
                )
            }
        }
    }
}
