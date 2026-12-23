package familyhub.app.ui.family

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.ui.LocalDemo
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.copied
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

/**
 * A one-time link made right now (an invite, a device link, a recovery link; IA `InviteLink`/`TimedLink`): the QR code,
 * the time left, the link to copy, the share sheet and the footnote (`OneTimeLinkView` of
 * `fh:ios/FamilyHub/UI/Family/FamilyParts.swift`, family-hub v1.11.0). When it has expired the QR code dims and only the
 * footnote stays; the caller offers a new one. The link is shown once and never kept.
 *
 * @param now the clock, so that a screen that also reacts to the expiry ticks once for both.
 * @param showsCountdown the time-left line; false shows nothing there (an invite lasts longer than a day's countdown
 *   suits).
 */
@Composable
fun OneTimeLinkView(
    url: String,
    expiresAt: Instant,
    now: Instant,
    shareText: String,
    footnote: String,
    qrLabel: String,
    modifier: Modifier = Modifier,
    showsCountdown: Boolean = true,
) {
    val demo = LocalDemo.current
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val expired = !expiresAt.isAfter(now)
    val haptic = LocalHapticFeedback.current
    var copied by remember { mutableStateOf(false) }
    var everCopied by remember { mutableStateOf(false) }
    // What the person copied does not outlive the link: an expired one is taken off the clipboard.
    LaunchedEffect(expired, everCopied) {
        if (expired && everCopied) LinkClipboard.clearIfHolds(context, url)
    }
    LaunchedEffect(copied) {
        if (copied) {
            delay(COPIED_MS)
            copied = false
        }
    }
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        QrCodeView(url, qrLabel, Modifier.alpha(if (expired) 0.2f else 1f))
        if (expired) {
            Text(stringResource(R.string.link_expired), color = FamilyHubTheme.colors.dangerText, style = MaterialTheme.typography.bodyMedium)
        } else if (showsCountdown) {
            val left = AppFormat.duration(Duration.between(now, expiresAt).seconds, locale)
            Text(
                stringResource(R.string.link_left, left),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (!expired) {
            CopyRow(url, copied) {
                LinkClipboard.copy(context, url)
                haptic.copied()
                copied = true
                everCopied = true
            }
            OutlinedButton(onClick = { if (demo != null) demo.explainDemo(R.string.demo_cant_link) else LinkClipboard.share(context, shareText, url) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Icon(painterResource(R.drawable.ic_share), contentDescription = null, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.invite_share), modifier = Modifier.padding(start = 8.dp))
            }
        }
        Text(
            footnote,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private const val COPIED_MS = 2_000L

/** The link in monospace, breaking after each `/`, with a copy button. */
@Composable
private fun CopyRow(url: String, copied: Boolean, copy: () -> Unit) {
    val hint = stringResource(R.string.ios_link_copy)
    val done = stringResource(R.string.common_copied)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(FamilyHubTheme.colors.surface3)
            .clickable(role = Role.Button, onClick = copy)
            .padding(12.dp)
            .semantics {
                contentDescription = hint
                stateDescription = if (copied) done else hint
            },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            url.replace("/", "/​"),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = FontFamily.Monospace,
        )
        Icon(
            painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_copy),
            contentDescription = null,
            tint = if (copied) FamilyHubTheme.colors.successText else MaterialTheme.colorScheme.primary,
        )
    }
}

/** What a one-time link does with the clipboard and the share sheet. */
object LinkClipboard {
    /**
     * Copies [url] as a sensitive clip: Android 13 and later keep it out of their own preview (`EXTRA_IS_SENSITIVE`).
     * Those show their own confirmation; older ones do not, so the app says «Copied».
     */
    fun copy(context: Context, url: String) {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return
        val clip = ClipData.newPlainText(null, url)
        clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        manager.setPrimaryClip(clip)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(context, R.string.common_copied, Toast.LENGTH_SHORT).show()
        }
    }

    /** Empties the clipboard when it still holds [url] (and nothing the person copied since). */
    fun clearIfHolds(context: Context, url: String) {
        val manager = context.getSystemService(ClipboardManager::class.java) ?: return
        val held = try {
            manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString()
        } catch (_: SecurityException) {
            // The system does not let a background app read it.
            null
        }
        if (held == url) manager.clearPrimaryClip()
    }

    /** The system's chooser for [text] and [url]: the person picks the app that carries the link. */
    fun share(context: Context, text: String, url: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "$text\n$url")
        }
        context.startActivity(Intent.createChooser(send, null))
    }
}
