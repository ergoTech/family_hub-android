package familyhub.app.ui.admin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.WorkersModel
import familyhub.app.ui.AdaptiveListItem
import familyhub.app.ui.DialogText
import familyhub.app.ui.family.AvatarTile
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.Section
import familyhub.app.ui.isLargeText
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.hubkit.models.AdminWorker
import familyhub.hubkit.models.WorkerState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

// The sessions of a module that declares workers, on its page between «Access» and «Manage»
// (`fh:ios/FamilyHub/UI/Admin/AdminWorkers.swift`, family-hub v1.23.0).

private val HubClock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).withZone(ZoneId.of("Europe/Warsaw"))

/** A clock time as the hub writes it: 24-hour, in the hub's zone, whatever the phone's settings. */
internal fun hubClock(time: Instant): String = HubClock.format(time)

/** The section; nothing until the hub answered with the module's sessions. */
@Composable
fun WorkersSection(model: WorkersModel, now: Instant) {
    val state = model.workers ?: return
    val running = state.runningCount
    Section(
        header = if (running == 0) {
            stringResource(R.string.sessions_header)
        } else {
            pluralStringResource(R.plurals.sessions_header_running, running, running)
        },
        footer = stringResource(R.string.sessions_footer, state.max),
    ) {
        AdaptiveListItem(
            headlineContent = { Text(stringResource(R.string.sessions_limit_row)) },
            modifier = Modifier.clickable(enabled = !model.busy, role = Role.Button, onClick = model::openLimit),
            supportingContent = { Text(stringResource(R.string.sessions_upto, state.limit)) },
            // The row's words start where the people's names do.
            leadingContent = if (state.workers.isEmpty()) null else { { Box(Modifier.size(32.dp)) } },
            // At the large sizes a chevron would take a line of its own.
            trailingContent = if (isLargeText()) null else {
                { Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null) }
            },
        )
        if (state.workers.isEmpty()) {
            Text(
                stringResource(R.string.sessions_empty),
                Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.workers.forEach { WorkerRow(model, it, now) }
    }
}

/**
 * One session. The whole row asks for its stop, so TalkBack reads it as one item whose action is «Stop …'s session»; a
 * session that stops already takes no tap.
 */
@Composable
private fun WorkerRow(model: WorkersModel, worker: AdminWorker, now: Instant) {
    val name = worker.person.ifEmpty { "—" }
    val meta = listOfNotNull(
        worker.family.ifEmpty { null },
        worker.since?.let { stringResource(R.string.session_since, hubClock(it)) },
        when (worker.state) {
            WorkerState.Stopping -> stringResource(R.string.session_stopping)
            WorkerState.Starting -> stringResource(R.string.session_starting)
            else -> worker.holdUntil?.takeIf { it > now }?.let { stringResource(R.string.session_hold, hubClock(it)) }
        },
    ).joinToString("\u00a0· ")
    val waits = model.stopping == worker.id
    val canStop = worker.state != WorkerState.Stopping && !waits
    val label = stringResource(R.string.session_stop_label, name)
    AdaptiveListItem(
        headlineContent = { Text(name) },
        modifier = if (canStop) {
            Modifier.clickable(enabled = !model.busy, onClickLabel = label, role = Role.Button) { model.ask(worker.id) }
        } else {
            Modifier.semantics(mergeDescendants = true) {}
        },
        supportingContent = { Text(meta) },
        leadingContent = { AvatarTile(worker.id, worker.person, worker.color) },
        trailingContent = when {
            waits -> {
                { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
            }
            canStop -> {
                { Icon(painterResource(R.drawable.ic_stop_circle), contentDescription = null) }
            }
            else -> null
        },
    )
}

/** The question before a stop, the sheet of the limit, and what the hub refused. */
@Composable
fun WorkersDialogs(hub: ActiveHub, model: WorkersModel) {
    model.asked?.let { worker ->
        val name = worker.person.ifEmpty { "—" }
        AlertDialog(
            onDismissRequest = model::dismissQuestion,
            title = { Text(stringResource(R.string.session_stop_title, name)) },
            text = { DialogText(stringResource(R.string.session_stop_text)) },
            confirmButton = {
                TextButton(
                    onClick = { hub.launch { model.stop(worker) } },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.session_stop_button)) }
            },
            dismissButton = {
                TextButton(onClick = model::dismissQuestion) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
    LimitSheet(hub, model)
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

/** «Sessions at once»: 1 to the module's most; «Save» stays off until another number is picked. */
@Composable
private fun LimitSheet(hub: ActiveHub, model: WorkersModel) {
    val state = model.workers ?: return
    val picked = model.picked ?: return
    SheetFrame(
        title = stringResource(R.string.sessions_limit_row),
        busy = model.saving,
        dismiss = model::dismissLimit,
        button = {
            PrimaryButton(
                title = stringResource(R.string.common_save),
                onClick = { hub.launch { model.saveLimit() } },
                modifier = Modifier.testTag(MODULE_SHEET_BUTTON_TAG),
                enabled = picked != state.limit,
                busy = model.saving,
            )
        },
    ) {
        Column(Modifier.selectableGroup()) {
            for (n in 1..state.max.coerceAtLeast(1)) {
                ListItem(
                    headlineContent = { Text(pluralStringResource(R.plurals.sessions_count, n, n)) },
                    modifier = Modifier.selectable(picked == n, enabled = !model.saving, role = Role.RadioButton) {
                        model.pick(n)
                    },
                    leadingContent = { RadioButton(selected = picked == n, onClick = null) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
        }
        SheetText(stringResource(R.string.sessions_sheet_footer, state.max))
    }
}
