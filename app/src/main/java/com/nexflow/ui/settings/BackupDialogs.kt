/*
 * Copyright 2026 NexFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.nexflow.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.data.backup.ConflictChoice
import com.nexflow.data.backup.EnableCandidate
import com.nexflow.data.backup.RejectReason
import com.nexflow.data.backup.RejectedBackupFlow
import com.nexflow.data.backup.RestoreOutcome
import com.nexflow.prefs.BackupReminder
import com.nexflow.ui.common.inContainerColors
import com.nexflow.ui.flows.detail.config.info
import java.text.DateFormat
import java.util.Date

/** Short enough to type on a phone, long enough that the file is not opened by guessing. */
internal const val MIN_BACKUP_PASSWORD = 8

/** What the dialogs can ask for. */
class BackupDialogActions(
    val dismiss: () -> Unit,
    val createBackup: (password: String) -> Unit,
    val unlock: (password: String) -> Unit,
    val restore: (ConflictChoice) -> Unit,
    val enable: (ids: List<String>) -> Unit,
)

@Composable
fun BackupDialogs(state: BackupUiState, actions: BackupDialogActions) {
    if (state.busy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.backup_working)) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {},
        )
        return
    }
    when (val dialog = state.dialog) {
        null -> Unit
        BackupDialog.ExportPassword -> ExportDialog(actions)
        is BackupDialog.RestorePassword -> UnlockDialog(dialog.wrong, actions)
        is BackupDialog.Preview -> PreviewDialog(dialog.summary, actions)
        is BackupDialog.Restored -> RestoredDialog(dialog.outcome, actions)
        is BackupDialog.Enabled -> AlertDialog(
            onDismissRequest = actions.dismiss,
            title = { Text(stringResource(R.string.backup_restored_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val (enabled, needAttention) = dialog.outcome
                    Text(pluralStringResource(R.plurals.backup_enabled_count, enabled, enabled))
                    if (needAttention > 0) {
                        Text(pluralStringResource(R.plurals.backup_need_attention, needAttention, needAttention))
                    }
                }
            },
            confirmButton = { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

@Composable
private fun RestoredDialog(outcome: RestoreOutcome, actions: BackupDialogActions) {
    val flows = outcome.enableable
    var unticked by rememberSaveable { mutableStateOf(listOf<String>()) }
    val chosen = flows.map { it.id }.filterNot { it in unticked }
    AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(R.string.backup_restored_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(pluralStringResource(R.plurals.backup_restored_count, outcome.restored, outcome.restored))
                if (outcome.skipped > 0) {
                    Text(pluralStringResource(R.plurals.backup_skipped_count, outcome.skipped, outcome.skipped))
                }
                if (flows.isNotEmpty()) {
                    Text(pluralStringResource(R.plurals.backup_were_enabled, flows.size, flows.size))
                    Column {
                        flows.forEach { flow ->
                            EnableRow(flow, checked = flow.id !in unticked) { checked ->
                                unticked = if (checked) unticked - flow.id else unticked + flow.id
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (flows.isNotEmpty()) {
                TextButton(onClick = { actions.enable(chosen) }, enabled = chosen.isNotEmpty()) {
                    Text(pluralStringResource(R.plurals.backup_enable, chosen.size, chosen.size))
                }
            } else {
                TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.action_ok)) }
            }
        },
        dismissButton = if (flows.isNotEmpty()) {
            { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.backup_not_now)) } }
        } else {
            null
        },
    )
}

@Composable
private fun EnableRow(flow: EnableCandidate, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val context = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column {
            // Bounded so that a long name cannot push its own risks off the screen.
            Text(flow.name, maxLines = 2, overflow = TextOverflow.Ellipsis)
            flow.risks.forEach { risk ->
                val label = risk.type.info(context).label
                Text(
                    text = risk.destination?.let {
                        val to = if ("{{" in it) stringResource(R.string.backup_risk_runtime, it) else it
                        stringResource(R.string.backup_risk_line, label, to)
                    } ?: label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ExportDialog(actions: BackupDialogActions) {
    // Plain remember on purpose: a password does not belong in the saved instance state.
    val password = remember { TextFieldState() }
    val repeat = remember { TextFieldState() }
    val typed = password.text.toString()
    val tooShort = typed.isNotEmpty() && typed.length < MIN_BACKUP_PASSWORD
    val mismatch = typed.isNotEmpty() && typed != repeat.text.toString()
    AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(R.string.backup_export)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(stringResource(R.string.backup_export_explain))
                OutlinedSecureTextField(
                    state = password,
                    label = { Text(stringResource(R.string.backup_password_optional)) },
                    supportingText = {
                        Text(
                            pluralStringResource(
                                R.plurals.backup_password_rule, MIN_BACKUP_PASSWORD, MIN_BACKUP_PASSWORD,
                            ),
                        )
                    },
                    isError = tooShort,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (typed.isNotEmpty()) {
                    OutlinedSecureTextField(
                        state = repeat,
                        label = { Text(stringResource(R.string.backup_password_repeat)) },
                        isError = repeat.text.isNotEmpty() && mismatch,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        stringResource(R.string.backup_password_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { actions.createBackup(typed) }, enabled = !tooShort && !mismatch) {
                Text(stringResource(R.string.backup_export_action))
            }
        },
        dismissButton = { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun UnlockDialog(wrong: Boolean, actions: BackupDialogActions) {
    val password = remember { TextFieldState() }
    AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            OutlinedSecureTextField(
                state = password,
                label = { Text(stringResource(R.string.backup_password)) },
                supportingText = if (wrong) {
                    { Text(stringResource(R.string.backup_wrong_password)) }
                } else {
                    null
                },
                isError = wrong && password.text.isEmpty(),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { actions.unlock(password.text.toString()) }, enabled = password.text.isNotEmpty()) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun PreviewDialog(summary: RestoreSummary, actions: BackupDialogActions) {
    var choice by rememberSaveable { mutableStateOf(ConflictChoice.KEEP_BOTH) }
    AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text(stringResource(R.string.backup_restore)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                summary.createdAtMillis?.let {
                    val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))
                    Text(stringResource(R.string.backup_made_at, date))
                }
                Text(pluralStringResource(R.plurals.backup_new_count, summary.newCount, summary.newCount))
                if (summary.identicalCount > 0) {
                    Text(
                        pluralStringResource(
                            R.plurals.backup_identical_count, summary.identicalCount, summary.identicalCount,
                        ),
                    )
                }
                if (summary.differentCount > 0) {
                    Text(
                        pluralStringResource(
                            R.plurals.backup_different_count, summary.differentCount, summary.differentCount,
                        ),
                    )
                    summary.replaceNames.forEach { name ->
                        Text("• $name", style = MaterialTheme.typography.bodySmall)
                    }
                    Column {
                        ChoiceRow(R.string.backup_keep_both, choice == ConflictChoice.KEEP_BOTH) {
                            choice = ConflictChoice.KEEP_BOTH
                        }
                        ChoiceRow(R.string.backup_replace, choice == ConflictChoice.REPLACE) {
                            choice = ConflictChoice.REPLACE
                        }
                    }
                }
                if (summary.rejected.isNotEmpty()) {
                    val count = summary.rejected.size
                    Text(pluralStringResource(R.plurals.backup_rejected_count, count, count))
                    summary.rejected.forEach { RejectedRow(it) }
                }
                if (!summary.secretsIncluded) {
                    Text(stringResource(R.string.backup_no_secrets), style = MaterialTheme.typography.bodySmall)
                }
                Text(stringResource(R.string.backup_restored_off), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(
                onClick = { actions.restore(choice) },
                enabled = summary.newCount + summary.identicalCount + summary.differentCount > 0,
            ) { Text(stringResource(R.string.backup_restore_action)) }
        },
        dismissButton = { TextButton(onClick = actions.dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Which flow and why, in the user's words; what the validator said sits apart, to copy. */
@Composable
private fun RejectedRow(rejected: RejectedBackupFlow) {
    val context = LocalContext.current
    val name = rejected.name.ifBlank { stringResource(R.string.backup_unnamed_flow) }
    val reason = when (val cause = rejected.reason) {
        RejectReason.ScreenSteps -> stringResource(R.string.backup_reason_ui_steps)
        is RejectReason.Step -> stringResource(
            R.string.import_rejected_step,
            cause.number,
            ActionType.entries.find { it.name == cause.actionType }?.info(context)?.label ?: cause.actionType,
        )
        RejectReason.Other -> stringResource(R.string.backup_reason_unusable)
    }
    Column {
        // A dialog's text is already the quieter colour, so the sentence is the one that steps up.
        Text(
            stringResource(R.string.backup_risk_line, name, reason),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (rejected.detail.isNotEmpty()) {
            SelectionContainer {
                Text(
                    rejected.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChoiceRow(labelRes: Int, selected: Boolean, onSelect: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, role = Role.RadioButton, onClick = onSelect)
            .padding(vertical = 8.dp),
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(stringResource(labelRes))
    }
}

internal val BackupReminder.labelRes: Int
    get() = when (this) {
        BackupReminder.OFF -> R.string.backup_reminder_off
        BackupReminder.WEEKLY -> R.string.backup_reminder_weekly
        BackupReminder.MONTHLY -> R.string.backup_reminder_monthly
    }

/** A sheet like the language and log retention pickers, so one choice looks like the others. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupReminderSheet(current: BackupReminder, onSelect: (BackupReminder) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.backup_reminder),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
        )
        Text(
            text = stringResource(R.string.backup_reminder_explain),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 16.dp),
        )
        BackupReminder.entries.forEach { reminder ->
            ListItem(
                colors = ListItemDefaults.inContainerColors(),
                headlineContent = { Text(stringResource(reminder.labelRes)) },
                leadingContent = { RadioButton(selected = reminder == current, onClick = null) },
                modifier = Modifier.selectable(
                    selected = reminder == current,
                    role = Role.RadioButton,
                    onClick = { onSelect(reminder) },
                ),
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}
