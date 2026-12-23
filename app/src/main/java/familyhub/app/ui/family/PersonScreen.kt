package familyhub.app.ui.family

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActionDroppedException
import familyhub.app.model.ActiveHub
import familyhub.app.model.FamilyModel
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.AppFormat
import familyhub.app.ui.DialogText
import familyhub.app.ui.warning
import familyhub.hubkit.icons.TileColor
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.RecoveryLinkInfo
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.models.Role
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * F3: a person of the family, for an owner: who they are, «Restore access» (only where the hub restores access) with the
 * live link and its «Revoke», and «Remove from family» (`PersonSheet` of `fh:ios/FamilyHub/UI/Family/PersonSheet.swift`,
 * family-hub v1.11.0). The web has no page without a permission catalog; the app has one so that recovery has a home.
 *
 * @param openRecovery F4 over this page.
 * @param close leaves the page.
 */
@Composable
fun PersonScreen(
    family: FamilyModel,
    id: String,
    name: String,
    openRecovery: () -> Unit,
    close: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val haptic = LocalHapticFeedback.current
    val now by produceState(Instant.now()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = Instant.now()
        }
    }
    val locale = LocalConfiguration.current.locales[0]
    // The member as the list holds it now (a live link may have changed under the page).
    val member = family.account?.members?.firstOrNull { it.id == id }
    var confirmsRemoval by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error: Throwable? by remember { mutableStateOf(null) }
    val revoked = stringResource(R.string.recovery_revoked)
    PageBack(close)
    PageScaffold(
        title = name,
        back = close,
        modifier = modifier,
        snackbar = snackbar,
        sidePadding = 0.dp,
    ) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AvatarTile(id, name, family.account?.peopleColors?.get(id), size = 64.dp)
            Text(name, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            if (member != null) {
                Text(
                    AppFormat.join(
                        stringResource(if (member.role == Role.Owner) R.string.role_owner else R.string.role_member),
                        stringResource(R.string.account_member_since, AppFormat.day(member.joinedAt, locale)),
                    ),
                    modifier = Modifier.padding(horizontal = 24.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        if (member != null && family.canRecover(member)) {
            Section(footer = stringResource(R.string.recovery_row_footer, name)) {
                val link = (member.recovery as? RecoveryState.Allowed)?.link?.takeIf { it.expiresAt.isAfter(now) }
                if (link != null) {
                    LiveLinkRow(link, name, now, locale, enabled = !busy) {
                        scope.launch {
                            busy = true
                            try {
                                family.revokeRecovery(member)
                                busy = false
                                haptic.warning()
                                snackbar.showSnackbar(revoked)
                            } catch (_: ActionDroppedException) {
                                // No longer wanted: nothing to say.
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                error = e
                            } finally {
                                busy = false
                            }
                        }
                    }
                }
                TileRow(R.drawable.ic_key, TileColor.Orange.color(), stringResource(R.string.recovery_title), onClick = openRecovery)
            }
        }
        Section {
            ListItem(
                headlineContent = {
                    if (busy) {
                        CircularProgressIndicator(Modifier.padding(4.dp), strokeWidth = 2.dp)
                    } else {
                        Text(
                            stringResource(R.string.account_member_remove),
                            modifier = Modifier.fillMaxWidth(),
                            color = FamilyHubTheme.colors.dangerText,
                            textAlign = TextAlign.Center,
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth().clickableUnless(busy) { confirmsRemoval = true },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
    }
    if (confirmsRemoval) {
        AlertDialog(
            onDismissRequest = { confirmsRemoval = false },
            title = { Text(stringResource(R.string.account_member_remove_confirm, name)) },
            text = { DialogText(stringResource(R.string.account_member_remove_text, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmsRemoval = false
                    scope.launch {
                        busy = true
                        try {
                            val target = member ?: return@launch
                            family.remove(target)
                            close()
                        } catch (_: ActionDroppedException) {
                            // Cancelled or no longer wanted: the page stays.
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e
                        } finally {
                            busy = false
                        }
                    }
                }) {
                    Text(stringResource(R.string.account_member_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmsRemoval = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    error?.let { ErrorDialog(it, dismiss = { error = null }) }
}

/** The live recovery link of a person: when it ends, who made it, and «Revoke». */
@Composable
private fun LiveLinkRow(link: RecoveryLinkInfo, name: String, now: Instant, locale: java.util.Locale, enabled: Boolean, revoke: () -> Unit) {
    val label = stringResource(R.string.recovery_revoke_label, name)
    AdaptiveListItem(
        headlineContent = { Text(stringResource(R.string.recovery_link)) },
        supportingContent = {
            Text(stringResource(R.string.recovery_live_row, AppFormat.relative(link.expiresAt, now, locale), link.createdBy.name))
        },
        trailingContent = {
            TextButton(
                onClick = revoke,
                enabled = enabled,
                modifier = Modifier.semanticsLabel(label),
            ) {
                Text(stringResource(R.string.account_invite_revoke), color = FamilyHubTheme.colors.dangerText)
            }
        },
    )
}

private const val CLOCK_TICK_MS = 60_000L
