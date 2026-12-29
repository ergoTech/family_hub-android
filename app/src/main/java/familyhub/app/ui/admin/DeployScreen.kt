package familyhub.app.ui.admin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.ActiveHub
import familyhub.app.model.AdminStore
import familyhub.app.model.DeployModel
import familyhub.app.model.DeployStart
import familyhub.app.model.JobKind
import familyhub.app.model.abbrevCommit
import familyhub.app.model.quoted
import familyhub.app.model.shortCommit
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.family.ErrorDialog
import familyhub.app.ui.family.PageScaffold
import familyhub.app.ui.family.PlaceholderRows
import familyhub.app.ui.family.Section
import familyhub.app.ui.onboarding.PrimaryButton
import familyhub.app.ui.onboarding.errorText
import familyhub.app.ui.services.ModuleTile
import familyhub.app.ui.services.TileSize
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.ModuleManifest
import familyhub.hubkit.models.PlanProblem
import familyhub.hubkit.models.PlanResponse
import kotlinx.coroutines.delay
import java.time.Duration
import java.time.Instant

// A5: install or update a module. Where it comes from → the deployer's plan → deploy (step-up) → the job, step by step
// (`fh:ios/FamilyHub/UI/Admin/AdminDeploy.swift`, family-hub v1.16.0).

/** The key under which A5's model survives a rotation ([ActiveHub.kept]). */
fun deployPageKey(module: String?): String = "deploy/${module.orEmpty()}"

/** The tags of the page's controls, for tests. */
const val DEPLOY_REPO_TAG = "deploy.repo"
const val DEPLOY_REF_TAG = "deploy.ref"
const val DEPLOY_PRIMARY_TAG = "deploy.primary"

/** After this many seconds of planning the page says why it takes long. */
private const val SLOW_PLAN_SECONDS = 10L

/**
 * A5 as a page of the Admin tab.
 *
 * @param openModule the module's page, after its install or update worked.
 * @param close back to A1, after a failed job.
 */
@Composable
fun DeployScreen(
    hub: ActiveHub,
    store: AdminStore,
    start: DeployStart,
    openModule: (String) -> Unit,
    close: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val model = remember(hub, start.module) { hub.kept(deployPageKey(start.module)) { DeployModel(start, hub, store) } }
    LaunchedEffect(model) { model.open() }
    DeployContent(hub, store, model, openModule, close, back, modifier)
}

/** A5 drawn from [model]; a test or a preview holds the model in the state it wants. */
@Composable
fun DeployContent(
    hub: ActiveHub,
    store: AdminStore,
    model: DeployModel,
    openModule: (String) -> Unit,
    close: () -> Unit,
    back: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val phase = model.phase
    val current = model.current ?: model.start.module?.let(store::module)
    val title = if (current != null) {
        stringResource(R.string.deploy_update_title, quoted(current.displayName(hub.language()), hub.locale))
    } else {
        stringResource(R.string.deploy_title)
    }
    // A new page for every phase, so that each one starts at its top.
    key(phase::class) {
        PageScaffold(
            title = title,
            back = back,
            modifier = modifier.imePadding(),
            buttons = buttonsFor(hub, model, openModule, close),
            sidePadding = 0.dp,
        ) {
            when (phase) {
                DeployModel.Phase.Waiting -> PlaceholderRows()
                DeployModel.Phase.Form -> SourceForm(hub, model)
                DeployModel.Phase.Planning -> Planning(model)
                is DeployModel.Phase.PlanFailed -> PlanFailed(phase.error) { hub.launch { model.retryPlan() } }
                is DeployModel.Phase.Plan ->
                    if (phase.plan.allowed) Plan(hub, store, model, phase.plan) else NotAllowed(model)
                DeployModel.Phase.Deploying -> JobStepView(hub, model)
            }
        }
    }
    model.error?.let { ErrorDialog(it, dismiss = { model.error = null }) }
}

/** The page's pinned buttons for the phase, or null for a phase without them. */
private fun buttonsFor(
    hub: ActiveHub,
    model: DeployModel,
    openModule: (String) -> Unit,
    close: () -> Unit,
): (@Composable ColumnScope.() -> Unit)? = when (val phase = model.phase) {
    DeployModel.Phase.Waiting, DeployModel.Phase.Planning -> null
    DeployModel.Phase.Form -> {
        {
            PrimaryButton(
                title = stringResource(R.string.deploy_check),
                onClick = { hub.launch { model.submitSource() } },
                modifier = Modifier.testTag(DEPLOY_PRIMARY_TAG),
                enabled = model.repo.isNotBlank(),
            )
        }
    }
    is DeployModel.Phase.PlanFailed -> {
        { EditSource(model) }
    }
    is DeployModel.Phase.Plan -> if (!phase.plan.allowed) {
        {
            OutlinedButton(onClick = model::editSource, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text(stringResource(R.string.deploy_edit))
            }
        }
    } else {
        { PlanButtons(hub, model, phase.plan) }
    }
    DeployModel.Phase.Deploying -> model.jobEnd?.let { end ->
        {
            if (end == JobState.Succeeded) {
                PrimaryButton(
                    title = stringResource(R.string.deploy_job_open),
                    onClick = { openModule(model.jobModuleId) },
                    modifier = Modifier.testTag(DEPLOY_PRIMARY_TAG),
                )
                Text(
                    stringResource(R.string.deploy_job_next),
                    Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            } else {
                PrimaryButton(
                    title = stringResource(R.string.offline_retry),
                    onClick = { hub.launch { model.retryAfterFailure() } },
                    modifier = Modifier.testTag(DEPLOY_PRIMARY_TAG),
                )
                TextButton(onClick = close, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.common_close))
                }
            }
        }
    }
}

@Composable
private fun EditSource(model: DeployModel) {
    TextButton(onClick = model::editSource, modifier = Modifier.fillMaxWidth(), enabled = !model.busy) {
        Text(stringResource(R.string.deploy_edit))
    }
}

// Source

@Composable
private fun SourceForm(hub: ActiveHub, model: DeployModel) {
    val mono = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            stringResource(R.string.deploy_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val invalid = model.repoError
        OutlinedTextField(
            value = model.repo,
            onValueChange = {
                if (it != model.repo) model.repoEdited()
                model.repo = it
            },
            modifier = Modifier.fillMaxWidth().testTag(DEPLOY_REPO_TAG),
            label = { Text(stringResource(R.string.deploy_repo)) },
            placeholder = { Text("owner/repo", style = mono) },
            textStyle = mono,
            isError = invalid,
            supportingText = if (invalid) {
                { Text(stringResource(R.string.deploy_repo_invalid)) }
            } else {
                null
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Next,
            ),
        )
        OutlinedTextField(
            value = model.ref,
            onValueChange = { model.ref = it },
            modifier = Modifier.fillMaxWidth().testTag(DEPLOY_REF_TAG),
            label = { Text(stringResource(R.string.deploy_ref)) },
            textStyle = mono,
            supportingText = { Text(stringResource(R.string.deploy_ref_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { hub.launch { model.submitSource() } }),
        )
    }
}

// Planning

@Composable
private fun Planning(model: DeployModel) {
    var now by remember { mutableStateOf(Instant.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = Instant.now()
        }
    }
    val seconds = Duration.between(model.planStartedAt, now).seconds.coerceAtLeast(0)
    val slow = stringResource(R.string.deploy_planning_slow)
    val clock = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CircularProgressIndicator(Modifier.size(48.dp))
        Text(
            stringResource(R.string.deploy_planning),
            style = MaterialTheme.typography.titleMedium,
            textAlign = TextAlign.Center,
        )
        model.source?.let { Mono("${it.repo}@${it.ref}") }
        Text(
            if (seconds >= SLOW_PLAN_SECONDS) "$clock · $slow" else clock,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun Mono(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun PlanFailed(error: Throwable, retry: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_warning),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = FamilyHubTheme.colors.warningText,
        )
        Text(errorText((error as? HubError)?.code ?: HubErrorCode.Internal), textAlign = TextAlign.Center)
        OutlinedButton(onClick = retry) { Text(stringResource(R.string.offline_retry)) }
    }
}

@Composable
private fun NotAllowed(model: DeployModel) {
    val pattern = model.source?.let { "${it.repo}@${it.ref}" }.orEmpty()
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_lock),
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = FamilyHubTheme.colors.warningText,
        )
        Text(
            stringResource(R.string.deploy_not_allowed_title),
            modifier = Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        // The text holds the server's command, which the person copies from here.
        SelectionContainer {
            Text(
                codeSpans(stringResource(R.string.deploy_not_allowed_text, pattern)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/**
 * [text] with what stands between backticks in a monospace face, without the backticks. In a right-to-left paragraph a
 * left-to-right mark follows each code part, so the «>» a command ends with stays at its end; the mark is outside the part.
 */
internal fun codeSpans(text: String, rtl: Boolean = false): AnnotatedString = buildAnnotatedString {
    text.split('`').forEachIndexed { i, part ->
        if (i % 2 == 0) {
            append(part)
        } else {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(part) }
            if (rtl) append(LEFT_TO_RIGHT_MARK)
        }
    }
}

private const val LEFT_TO_RIGHT_MARK = '\u200E'

// The plan

@Composable
private fun ColumnScope.PlanButtons(hub: ActiveHub, model: DeployModel, plan: PlanResponse) {
    val name = quoted(plan.manifest.name.ifEmpty { plan.manifest.id }, hub.locale)
    if (model.isInstalled(plan)) {
        OutlinedButton(onClick = model::editSource, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Text(stringResource(R.string.deploy_edit))
        }
        return
    }
    val blocked = model.isBlocked(plan)
    PrimaryButton(
        title = stringResource(
            if (model.target(plan) != null) R.string.deploy_update_button else R.string.deploy_install_button,
            name,
        ),
        onClick = { hub.launch { model.deploy(plan) } },
        modifier = Modifier.testTag(DEPLOY_PRIMARY_TAG),
        enabled = !blocked,
        busy = model.busy,
    )
    if (blocked) {
        Text(
            stringResource(R.string.deploy_blocked),
            Modifier.fillMaxWidth(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
    EditSource(model)
}

@Composable
private fun Plan(hub: ActiveHub, store: AdminStore, model: DeployModel, plan: PlanResponse) {
    val manifest = plan.manifest
    PlanHeader(hub, store, model, plan)
    if (plan.problems.isNotEmpty()) {
        Section(header = stringResource(R.string.deploy_problems)) { plan.problems.forEach { ProblemRow(it) } }
    }
    Inside(hub, plan)
    val names = model.secretNames(plan)
    if (names.isNotEmpty()) {
        val footer = if (model.target(plan) != null) R.string.deploy_secrets_update else R.string.deploy_secrets_new
        Section(header = stringResource(R.string.deploy_secrets), footer = stringResource(footer)) {
            names.forEach { name ->
                OutlinedTextField(
                    value = model.secrets[name].orEmpty(),
                    onValueChange = { model.secrets = model.secrets + (name to it) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    label = { Text(name, fontFamily = FontFamily.Monospace) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                    ),
                )
            }
        }
    }
    val updating = model.start.module
    if (updating != null && manifest.id != updating && model.current != null) {
        Text(
            stringResource(R.string.deploy_other_id, manifest.id),
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            style = MaterialTheme.typography.bodySmall,
            color = FamilyHubTheme.colors.warningText,
        )
    }
}

@Composable
private fun PlanHeader(hub: ActiveHub, store: AdminStore, model: DeployModel, plan: PlanResponse) {
    val manifest = plan.manifest
    val target = model.target(plan)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp).semantics(mergeDescendants = true) {},
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ModuleTile(hub, manifest.id, size = TileSize.Header)
        Text(
            manifest.name.ifEmpty { manifest.id },
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Mono("${manifest.id} · v${manifest.version}")
        if (manifest.description.isNotEmpty()) {
            Text(
                manifest.description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        if (target != null && plan.commit.isNotEmpty()) {
            val from = listOfNotNull(store.releases[target.id]?.installed?.tag, target.tag).firstOrNull { it.isNotEmpty() }
                ?: abbrevCommit(target.commit)
            val to = plan.tag?.takeIf { it.isNotEmpty() } ?: abbrevCommit(plan.commit)
            if (model.isInstalled(plan)) {
                Text(
                    stringResource(R.string.deploy_installed),
                    Modifier.padding(top = 6.dp),
                    style = MaterialTheme.typography.titleMedium,
                    textAlign = TextAlign.Center,
                )
                Mono(if (from == abbrevCommit(plan.commit)) from else "$from · ${abbrevCommit(plan.commit)}")
            } else {
                Text("$from → $to", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleMedium)
                if (from != abbrevCommit(target.commit) || to != abbrevCommit(plan.commit)) {
                    Mono("${abbrevCommit(target.commit)} → ${abbrevCommit(plan.commit)}")
                }
            }
        }
    }
}

@Composable
private fun ProblemRow(problem: PlanProblem) {
    ListItem(
        headlineContent = { Text(problem.message) },
        supportingContent = { Text(problem.code, fontFamily = FontFamily.Monospace) },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        leadingContent = {
            Icon(
                painterResource(if (problem.fatal) R.drawable.ic_close else R.drawable.ic_warning),
                contentDescription = null,
                tint = if (problem.fatal) FamilyHubTheme.colors.danger else FamilyHubTheme.colors.warningText,
            )
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** «What's inside»: the commit and what the manifest declares. */
@Composable
private fun Inside(hub: ActiveHub, plan: PlanResponse) {
    val manifest = plan.manifest
    val none = stringResource(R.string.deploy_none)
    fun list(items: List<String>) = if (items.isEmpty()) none else items.joinToString(", ")
    val language = hub.locale.language
    Section(header = stringResource(R.string.deploy_inside)) {
        Fact(stringResource(R.string.deploy_commit), shortCommit(plan.commit), mono = true)
        val reads = manifest.tools.count { it.access != "write" }
        Fact(
            stringResource(R.string.deploy_tools),
            manifest.tools.size.toString(),
            subtitle = stringResource(R.string.deploy_tools_split, reads, manifest.tools.size - reads),
        )
        Fact(stringResource(R.string.deploy_storage), storage(manifest, none))
        Fact(stringResource(R.string.deploy_processes), list(manifest.processes.keys.sorted()))
        Fact(stringResource(R.string.deploy_egress), list(manifest.egress))
        Fact(stringResource(R.string.deploy_setup), list(manifest.setup.map { it.label.text(language).ifEmpty { it.key } }))
    }
}

@Composable
private fun storage(manifest: ModuleManifest, none: String): String {
    val parts = mutableListOf<String>()
    if (manifest.storage.volume) parts += stringResource(R.string.deploy_storage_volume)
    manifest.storage.database?.takeIf { it.isNotEmpty() }?.let { parts += stringResource(R.string.deploy_storage_db, it) }
    return if (parts.isEmpty()) none else parts.joinToString(" · ")
}

/** A title and its value under it: a long list of hosts or fields gets the row's whole width. */
@Composable
private fun Fact(title: String, value: String, subtitle: String? = null, mono: Boolean = false) {
    ListItem(
        overlineContent = { Text(title) },
        headlineContent = { Text(value, fontFamily = if (mono) FontFamily.Monospace else null) },
        supportingContent = subtitle?.let { { Text(it) } },
        modifier = Modifier.semantics(mergeDescendants = true) {},
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

// The job

@Composable
private fun JobStepView(hub: ActiveHub, model: DeployModel) {
    val jobModel = model.jobModel ?: return
    val name = quoted(model.jobModuleName, hub.locale)
    val updating = model.start.module != null && model.current != null
    if (model.jobEnd != JobState.Succeeded) {
        Text(
            stringResource(if (updating) R.string.deploy_job_updating else R.string.deploy_job_installing, name),
            Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    JobProgress(
        hub, jobModel, JobKind.Deploy, name,
        doneText = stringResource(if (updating) R.string.deploy_job_updated else R.string.deploy_job_installed, name),
    )
}
