package familyhub.app.ui.family

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActionDroppedException
import familyhub.app.model.NoticeConnection
import familyhub.app.model.RecoveryNoticeDialog
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.AppFormat
import familyhub.app.ui.DialogText
import familyhub.hubkit.icons.TileColor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * O10's notice for a person whose connections survived the recovery: the words, the connections and «Disconnect all»
 * (`RecoveryNoticeSheet` of `fh:ios/FamilyHub/UI/Family/RecoveryNoticeSheet.swift`, family-hub v1.11.0). A bottom sheet
 * over whatever is on screen; its button closes it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecoveryNoticeSheet(notice: RecoveryNoticeDialog, modifier: Modifier = Modifier) {
    // While the connections are being ended nothing closes the sheet: the loop would be cut short.
    var busy by remember { mutableStateOf(false) }
    val closable by rememberUpdatedState(!busy)
    ModalBottomSheet(
        onDismissRequest = { if (closable) notice.close() },
        modifier = modifier,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { closable }),
    ) {
        RecoveryNoticeContent(notice, busy, { busy = it })
    }
}

/** The sheet's content, on its own for a test and a screenshot. */
@Composable
fun RecoveryNoticeContent(
    notice: RecoveryNoticeDialog,
    busy: Boolean,
    setBusy: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var remaining by remember { mutableStateOf(notice.connections) }
    var confirms by rememberSaveable { mutableStateOf(false) }
    var disconnected by remember { mutableStateOf(false) }
    var error: Throwable? by remember { mutableStateOf(null) }
    Column(modifier.fillMaxWidth().navigationBarsPadding()) {
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(painterResource(R.drawable.ic_key), contentDescription = null, modifier = Modifier.size(40.dp), tint = Color(0xFFFF9F0A))
            Text(
                notice.title,
                modifier = Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                notice.message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            ConnectionsBlock(remaining, disconnected, busy, askToDisconnect = { confirms = true })
        }
        Button(
            onClick = notice::close,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 24.dp),
        ) {
            Text(notice.button, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(16.dp))
    }
    if (confirms) {
        AlertDialog(
            onDismissRequest = { confirms = false },
            title = { Text(stringResource(R.string.recovery_notice_disconnect_all_confirm)) },
            text = { DialogText(stringResource(R.string.recovery_notice_disconnect_all_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirms = false
                    scope.launch {
                        setBusy(true)
                        try {
                            notice.disconnectAll()
                            disconnected = true
                            remaining = emptyList()
                        } catch (_: ActionDroppedException) {
                            // Cancelled or no longer wanted: nothing to say.
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            error = e
                        } finally {
                            setBusy(false)
                        }
                    }
                }) {
                    Text(stringResource(R.string.recovery_notice_disconnect_all), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirms = false }) { Text(stringResource(R.string.common_cancel)) } },
        )
    }
    error?.let { ErrorDialog(it, dismiss = { error = null }) }
}

@Composable
private fun ConnectionsBlock(connections: List<NoticeConnection>, disconnected: Boolean, busy: Boolean, askToDisconnect: () -> Unit) {
    if (disconnected) {
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = FamilyHubTheme.colors.successText)
            Text(stringResource(R.string.recovery_notice_disconnected), style = MaterialTheme.typography.bodyMedium)
        }
    } else if (connections.isNotEmpty()) {
        val locale = LocalConfiguration.current.locales[0]
        Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.recovery_notice_connections),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(FamilyHubTheme.colors.surface3.copy(alpha = 0.5f))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                connections.forEach { connection ->
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val (icon, color) = assistantTile(connection.assistant)
                        IconTile(icon, color)
                        Column(Modifier.weight(1f)) {
                            Text(connection.assistantName, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                AppFormat.join(
                                    connection.service(locale.toLanguageTag()),
                                    connection.since?.let { stringResource(R.string.connect_connected_on, AppFormat.day(it, locale)) },
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.recovery_notice_connections_text),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = askToDisconnect, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                if (busy) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(R.drawable.ic_bolt), contentDescription = null, modifier = Modifier.size(20.dp))
                }
                Text(stringResource(R.string.recovery_notice_disconnect_all), modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

/** ChatGPT: a bubble on green; Claude: a star on orange; any other assistant a neutral glyph (IA `AssistantTile`). */
private fun assistantTile(assistant: String): Pair<Int, Color> = when (assistant) {
    "chatgpt" -> R.drawable.ic_chat to TileColor.Green.color()
    "claude" -> R.drawable.ic_sparkle to TileColor.Orange.color()
    else -> R.drawable.ic_link to TileColor.Gray.color()
}
