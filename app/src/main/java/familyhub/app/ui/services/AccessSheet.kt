package familyhub.app.ui.services

import android.content.res.Resources
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import familyhub.app.R
import familyhub.app.model.AccessSummary
import familyhub.app.model.ServiceCard
import familyhub.app.model.ServicesModel
import familyhub.app.ui.family.ErrorDialog
import familyhub.hubkit.models.Member
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.Role as PersonRole
import kotlinx.coroutines.launch

/**
 * What the «Who can use it» row says (the web's wording): the whole family, only the owner, the owner and one or two named
 * people, or the owner and a count.
 */
fun accessText(resources: Resources, access: ModuleAccess, members: List<Member>): String =
    when (val words = AccessSummary.words(access, members)) {
        AccessSummary.Words.All -> resources.getString(R.string.access_all)
        AccessSummary.Words.OnlyYou -> resources.getString(R.string.access_only_you)
        is AccessSummary.Words.YouAnd -> resources.getString(R.string.access_you_and, words.names.joinToString(", "))
        is AccessSummary.Words.YouAndMore -> resources.getQuantityString(R.plurals.access_you_and_more, words.count, words.count)
    }

/**
 * The owner's «Who can use it» sheet: the whole family, or selected people (the owners always in, ticked and locked).
 * Save asks the hub through [ServicesModel.setAccess] (with the step-up) and closes when it is stored
 * (`fh:ios/FamilyHub/UI/Services/AccessSheet.swift`, family-hub v1.11.0).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccessSheet(card: ServiceCard, model: ServicesModel, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val stored = card.module?.access ?: ModuleAccess.All
    var mode by remember { mutableStateOf(stored.mode) }
    var ticked by remember { mutableStateOf(stored.people.toSet()) }
    var saving by remember { mutableStateOf(false) }
    var error: Throwable? by remember { mutableStateOf(null) }
    // The owners come first and are always in; the others are the ones to tick.
    val members = model.members
    val owners = members.filter { it.role == PersonRole.Owner }.sortedByDescending { it.you }
    val others = members.filter { it.role != PersonRole.Owner }
    // What Save would send: the ticked people the family still has, sorted as the hub stores them.
    val draft = if (mode == ModuleAccess.Mode.Selected) {
        ModuleAccess.selected(others.map { it.id }.filter { it in ticked }.sorted())
    } else {
        ModuleAccess.All
    }
    val unchanged = draft == stored.let { if (it.mode == ModuleAccess.Mode.Selected) ModuleAccess.selected(it.people.sorted()) else it }
    ModalBottomSheet(
        onDismissRequest = { if (!saving) dismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true, confirmValueChange = { !saving }),
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = dismiss, enabled = !saving) { Text(stringResource(R.string.common_cancel)) }
                Text(
                    stringResource(R.string.access_title),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.titleMedium,
                )
                if (saving) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp).size(24.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(
                        onClick = {
                            scope.launch {
                                saving = true
                                try {
                                    if (model.setAccess(card, draft)) {
                                        dismiss()
                                    } else if (model.error != null) {
                                        // Shown here, over the sheet, not behind it on the page.
                                        error = model.error
                                        model.error = null
                                    }
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        enabled = !unchanged,
                    ) { Text(stringResource(R.string.common_save)) }
                }
            }
            Column(Modifier.verticalScroll(rememberScrollState())) {
                ModePicker(mode, onChange = { mode = it }, enabled = !saving)
                if (mode == ModuleAccess.Mode.Selected) {
                    Text(
                        stringResource(R.string.access_people),
                        modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    owners.forEach { OwnerRow(it) }
                    others.forEach { person ->
                        val on = person.id in ticked
                        ListItem(
                            headlineContent = { Text(person.name) },
                            trailingContent = { Checkbox(checked = on, onCheckedChange = null, enabled = !saving) },
                            modifier = Modifier.toggleable(
                                value = on,
                                enabled = !saving,
                                role = Role.Checkbox,
                                onValueChange = { ticked = if (on) ticked - person.id else ticked + person.id },
                            ),
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                    Text(
                        stringResource(R.string.access_footer),
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
    error?.let { ErrorDialog(it, dismiss = { error = null }) }
}

@Composable
private fun ModePicker(mode: ModuleAccess.Mode, onChange: (ModuleAccess.Mode) -> Unit, enabled: Boolean) {
    val options = listOf(ModuleAccess.Mode.All to R.string.access_all, ModuleAccess.Mode.Selected to R.string.access_selected)
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = mode == value,
                onClick = { onChange(value) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                enabled = enabled,
            ) { Text(stringResource(label)) }
        }
    }
}

/** An owner: ticked and locked, not a control. A screen reader reads it as selected and dimmed. */
@Composable
private fun OwnerRow(owner: Member) {
    ListItem(
        headlineContent = { Text(owner.name) },
        supportingContent = { Text(stringResource(R.string.access_owner)) },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Checkbox(checked = true, onCheckedChange = null, enabled = false)
                Icon(painterResource(R.drawable.ic_lock), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        modifier = Modifier.semantics(mergeDescendants = true) { disabled() }.clickable(enabled = false) {},
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
