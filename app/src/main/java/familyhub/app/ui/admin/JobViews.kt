package familyhub.app.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.JobKind
import familyhub.app.model.JobModel
import familyhub.app.model.StepLook
import familyhub.app.model.StepRow
import familyhub.app.model.humanStepName
import familyhub.app.model.quoted
import familyhub.app.model.stepRows
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.CompactError
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.turned
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.JobState

// A10: a deployer job, in place on A5 and in a sheet for a module's action
// (`fh:ios/FamilyHub/UI/Admin/AdminJobs.swift`, family-hub v1.16.0).

/** The tag of the build log's row, for tests. */
const val JOB_LOG_TAG = "job.log"

/**
 * The steps, the outcome and the build log of [model]'s job. While it is on the screen and the app is in front, the job
 * is read every second until it ends.
 *
 * @param moduleName the module's name in quotes, for the success words.
 * @param doneText the words of success when they differ from the kind's (an update says «is updated»).
 */
@Composable
fun JobProgress(
    hub: ActiveHub,
    model: JobModel,
    kind: JobKind,
    moduleName: String,
    modifier: Modifier = Modifier,
    doneText: String? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Read again when the person retries, and when the hub answers again after it did not.
    LaunchedEffect(model, model.attempt, hub.refreshEpoch, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.run(hub) }
    }
    val job = model.job
    val error = model.error
    Column(modifier.fillMaxWidth()) {
        if (job != null) {
            JobContent(job, doneText ?: stringResource(kind.done, moduleName))
        }
        // Also under the steps of a job already read: a read that failed stops the reading until «Retry».
        if (error != null) {
            CompactError(error, retry = model::retry)
        } else if (job == null) {
            PlaceholderRows()
        }
    }
}

@Composable
private fun JobContent(job: DeployerJob, doneText: String) {
    if (job.state == JobState.Succeeded) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_check_circle),
                contentDescription = null,
                modifier = Modifier.size(56.dp),
                tint = FamilyHubTheme.colors.successText,
            )
            Text(
                doneText,
                modifier = Modifier.semantics {
                    heading()
                    liveRegion = LiveRegionMode.Polite
                },
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
            )
        }
    }
    if (job.state == JobState.Queued) {
        Section { Quiet(stringResource(R.string.job_queued)) }
    }
    val rows = job.stepRows
    val failed = job.state == JobState.Failed
    if (rows.isEmpty()) {
        if (job.state != JobState.Succeeded) Section { Quiet(stringResource(R.string.job_waiting)) }
    } else {
        Section { rows.forEach { StepLine(it, failed) } }
    }
    if (failed) {
        Section { FailedLine(rows.firstOrNull { it.look == StepLook.Failed }) }
    }
    if (job.logTail.isNotEmpty()) {
        Section { BuildLog(job.logTail, openByDefault = failed) }
    }
}

/** A step's name in the screen's language. */
@Composable
private fun stepName(name: String): String {
    val resources = LocalResources.current
    return humanStepName(name, resources::getString)
}

@Composable
private fun Quiet(text: String) {
    Text(text, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun StepLine(row: StepRow, failedJob: Boolean) {
    val notRun = failedJob && row.look == StepLook.Pending
    val words = stringResource(
        when (row.look) {
            StepLook.Done -> R.string.ios_job_step_done
            StepLook.Failed -> R.string.ios_job_step_failed
            StepLook.Running -> R.string.ios_job_step_running
            StepLook.Pending -> if (notRun) R.string.job_not_run else R.string.ios_job_step_pending
        },
    )
    Row(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { stateDescription = words }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { StepGlyph(row.look) }
        Column {
            Text(
                stepName(row.step.name),
                color = if (row.look == StepLook.Pending) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
            )
            val detail = if (notRun) words else row.step.detail?.takeIf { it.isNotEmpty() && row.look != StepLook.Pending }
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun StepGlyph(look: StepLook) {
    when (look) {
        StepLook.Done -> Icon(
            painterResource(R.drawable.ic_check_circle), contentDescription = null, tint = FamilyHubTheme.colors.successText,
        )
        StepLook.Failed -> Icon(painterResource(R.drawable.ic_close), contentDescription = null, tint = FamilyHubTheme.colors.danger)
        StepLook.Running -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        StepLook.Pending -> Box(Modifier.size(18.dp).border(1.5.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
    }
}

@Composable
private fun FailedLine(failed: StepRow?) {
    val words = if (failed == null) {
        stringResource(R.string.job_failed)
    } else {
        val base = stringResource(R.string.job_failed_step, stepName(failed.step.name))
        failed.step.detail?.takeIf { it.isNotEmpty() }?.let { "$base $it" } ?: base
    }
    Row(
        Modifier.fillMaxWidth().padding(16.dp).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(painterResource(R.drawable.ic_warning), contentDescription = null, tint = FamilyHubTheme.colors.warningText)
        Text(words)
    }
}

/** The build's output behind a row that opens; open from the start for a failed job. */
@Composable
private fun BuildLog(log: String, openByDefault: Boolean) {
    var chosen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    val open = chosen ?: openByDefault
    Row(
        Modifier.fillMaxWidth().testTag(JOB_LOG_TAG).clickable(role = Role.Button) { chosen = !open }
            // Says to a screen reader whether the log is open.
            .semantics {
                if (open) {
                    collapse {
                        chosen = false
                        true
                    }
                } else {
                    expand {
                        chosen = true
                        true
                    }
                }
            }
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.job_log), Modifier.weight(1f))
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            modifier = Modifier.rotate(turned(if (open) 270f else 90f)),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (open) {
        Box(Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
            SelectionContainer {
                Text(
                    log,
                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/**
 * A10 as a sheet, for a job a module's action started (`JobSheet`): the title names the kind, closing never stops the
 * job, and «Done» comes after it worked. A removal that worked closes the sheet by itself.
 *
 * @param onSucceeded what to do once a removal ended well (leave the removed module's page).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobSheet(
    hub: ActiveHub,
    store: AdminStore,
    job: DeployerJob,
    moduleName: String,
    close: () -> Unit,
    onSucceeded: () -> Unit = {},
) {
    val kind = JobKind.of(job.kind)
    val name = quoted(moduleName, hub.locale)
    val model = remember(hub, job.id) { JobModel(job) }
    val finishedClose by rememberUpdatedState(close)
    val finishedRemoval by rememberUpdatedState(onSucceeded)
    model.onEnd = { ended ->
        store.jobEnded()
        if (ended.state == JobState.Succeeded && kind == JobKind.Remove) {
            finishedClose()
            finishedRemoval()
        }
    }
    ModalBottomSheet(onDismissRequest = close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(kind.title, name),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton(onClick = close) {
                    Icon(painterResource(R.drawable.ic_close), contentDescription = stringResource(R.string.common_close))
                }
            }
            JobProgress(
                hub, model, kind, name,
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            )
            if (model.job?.state == JobState.Succeeded) {
                PrimaryButton(
                    title = stringResource(R.string.common_done),
                    onClick = close,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }
        }
    }
}
