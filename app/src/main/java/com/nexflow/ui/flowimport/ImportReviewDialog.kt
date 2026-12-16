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
package com.nexflow.ui.flowimport

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.ReportProblem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.ui.flows.detail.config.info
import com.nexflow.core.flowschema.ImportWarnings

/** The review belongs to the importing destination, so it resumes after the editor is popped. */
@Composable
internal fun ImportReviewHost(
    viewModel: ImportViewModel,
    onOpenItem: (flowId: String, itemId: String) -> Unit,
) {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val result by viewModel.result.collectAsState()
    if (state != Lifecycle.State.RESUMED) return
    var ready by remember(viewModel) { mutableStateOf(false) }
    LaunchedEffect(viewModel) {
        viewModel.refreshReview()
        ready = true
    }
    val review = result ?: return
    if (ready) {
        ImportReviewDialog(review, onDismiss = viewModel::clearResult, onOpenItem = onOpenItem)
    }
}

/**
 * What the user sees after an import: the count, then the things that need their attention **one
 * at a time**, in the same shape as the permission wizard.
 *
 * An import of a real MacroDroid backup can raise dozens of warnings. Listed together they were a
 * wall of text the user could only dismiss; taken one at a time each has room to say what happened
 * and what to do, and — when the warning knows which item it is about — to open that item directly.
 */
@Composable
fun ImportReviewDialog(
    result: ImportResult,
    onDismiss: () -> Unit,
    onOpenItem: (flowId: String, itemId: String) -> Unit,
) {
    val context = LocalContext.current
    var index by rememberSaveable(result) { mutableIntStateOf(0) }
    val warnings = remember(result) { result.warnings }
    val current = warnings.getOrNull(index)

    val isLast = index >= warnings.lastIndex

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = when {
                    result.failed -> Icons.Outlined.ErrorOutline
                    current != null -> Icons.Outlined.ReportProblem
                    else -> Icons.Outlined.CheckCircle
                },
                contentDescription = null,
            )
        },
        title = {
            Text(
                when {
                    result.failed -> stringResource(R.string.flows_import_failed)
                    current != null -> stringResource(R.string.import_review_title)
                    else -> stringResource(R.string.flows_import_complete)
                },
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (result.rejectedMacros.isNotEmpty()) {
                    Text(stringResource(R.string.import_macros_rejected))
                    for (macro in result.rejectedMacros) {
                        Text(macro.name, style = MaterialTheme.typography.titleSmall)
                        for (issue in macro.conversionIssues) {
                            val detail = issue.args.joinToString()
                            Text(if (detail.isEmpty()) issue.title(context) else "${issue.title(context)} ($detail)")
                        }
                        for (error in macro.validationErrors) Text(error)
                    }
                }
                when {
                    result.readError != null -> {
                        Text(stringResource(result.readError))
                        // The decoder's wording is English and technical: kept for whoever wrote the file
                        // (selectable, to paste back), but not part of the sentence the user reads.
                        if (!result.readErrorDetail.isNullOrBlank()) {
                            SelectionContainer {
                                Text(
                                    result.readErrorDetail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    result.rejected.isNotEmpty() -> {
                        Text(stringResource(R.string.iw_schema_error))
                        // Which step, in the editor's numbering and words, then what to do about it.
                        for (step in result.rejectedSteps) {
                            val label = ActionType.entries.find { it.name == step.actionType }?.info(context)?.label
                                ?: step.actionType
                            Text(
                                stringResource(R.string.import_rejected_step, step.number, label),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        Text(stringResource(R.string.import_rejected_fix))
                        // The details are for whoever wrote the file; they stay as the validator says them,
                        // and are selectable so they can be pasted back to that person or AI.
                        SelectionContainer {
                            Text(
                                text = result.rejected.joinToString("\n") { "• $it" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    current == null -> Text(
                        pluralStringResource(R.plurals.flows_imported_count, result.imported, result.imported),
                    )

                    else -> {
                        // Position first: the user needs to know how much is left before reading.
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = stringResource(R.string.import_review_step, index + 1, warnings.size),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            if (current.flowName.isNotBlank()) {
                                Text(
                                    text = current.flowName,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        LinearProgressIndicator(
                            progress = { (index + 1f) / warnings.size },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(current.title(context), style = MaterialTheme.typography.titleSmall)
                        val remaining = warnings.filter { it.code == ImportWarnings.NEEDS_BINDING }
                        if (remaining.isNotEmpty()) {
                            Text(
                                pluralStringResource(R.plurals.import_review_pending_bindings, remaining.size, remaining.size),
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                        current.bindingLabel(context)?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
                        Text(
                            text = current.body(context),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (current.code == ImportWarnings.NEEDS_BINDING) {
                            current.args.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { Text(it) }
                        }
                    }
                }
            }
        },
        confirmButton = {
            when {
                result.failed || current == null ->
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) }

                // Only offer to open the item when the warning knows which one it is about.
                current.isFixable -> TextButton(
                    onClick = {
                        onOpenItem(current.flowId!!, current.itemId!!)
                    },
                ) { Text(stringResource(R.string.import_review_fix)) }

                else -> TextButton(onClick = { if (isLast) onDismiss() else index++ }) {
                    Text(
                        stringResource(
                            if (isLast) R.string.import_review_done else R.string.import_review_next,
                        ),
                    )
                }
            }
        },
        dismissButton = {
            // Only when there is something else to offer: a lone "next" needs no twin.
            if (!result.failed && current?.isFixable == true) {
                TextButton(onClick = { if (isLast) onDismiss() else index++ }) {
                    Text(
                        stringResource(
                            if (isLast) R.string.import_review_done else R.string.import_review_skip,
                        ),
                    )
                }
            }
        },
    )
}
