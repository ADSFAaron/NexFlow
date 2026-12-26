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
package com.nexflow.ui.store

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.data.store.StoreListing
import java.util.Locale

/**
 * "Update available": what the new version changed, then one row per installed copy that is behind the store, with the setup fields
 * the new version added (answered here, before the update), and what the last attempt came to.
 */
@Composable
internal fun UpdateSection(
    updates: List<CopyUpdate>,
    state: StoreDetailState,
    storeVersion: Int,
    locale: Locale,
    onEditField: (fieldId: String) -> Unit,
    onUpdate: (flowId: String) -> Unit,
) {
    if (updates.isEmpty() && state.notice !is UpdateNotice.Updated) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (updates.isNotEmpty()) {
            Text(stringResource(R.string.store_update_title), style = MaterialTheme.typography.titleMedium)
            // Plain text on purpose, like the description: a stranger wrote it.
            state.meta?.let { StoreListing.pick(it.changelog, locale) }?.let { changes ->
                Text(stringResource(R.string.store_update_changes, storeVersion), style = MaterialTheme.typography.labelLarge)
                Text(changes, style = MaterialTheme.typography.bodyMedium)
            }
        }
        updates.forEach { copy ->
            Text(stringResource(R.string.store_update_copy, copy.name, copy.installedVersion, storeVersion))
            if (copy.newFields.isNotEmpty()) {
                Text(
                    stringResource(R.string.store_update_new_fields),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                copy.newFields.forEach { field ->
                    val value = state.setupValues[field.id].orEmpty()
                    TextButton(onClick = { onEditField(field.id) }) {
                        Text(
                            "${setupLabel(field, locale)}: " + when {
                                value.isBlank() && !field.required -> stringResource(R.string.store_setup_optional)
                                value.isBlank() -> stringResource(R.string.store_setup_empty)
                                field.secret -> SECRET_MASK
                                else -> value
                            },
                        )
                    }
                }
            }
            val ready = copy.newFields.all { !it.required || !state.setupValues[it.id].isNullOrBlank() }
            Button(
                onClick = { onUpdate(copy.flowId) },
                enabled = ready && state.updating == null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (state.updating == copy.flowId) R.string.store_updating else R.string.store_update_action))
            }
        }
        when (val notice = state.notice) {
            is UpdateNotice.Updated -> {
                Text(stringResource(R.string.store_update_done, notice.version))
                if (notice.disabledForChange) {
                    Text(stringResource(R.string.store_update_disabled_changed), color = MaterialTheme.colorScheme.error)
                }
            }
            is UpdateNotice.Failed -> Text(installErrorText(notice.error), color = MaterialTheme.colorScheme.error)
            else -> Unit
        }
    }
}

/** A copy the user changed is never overwritten; this asks what to do with the new version instead. */
@Composable
internal fun ModifiedCopyDialog(onSaveCopy: () -> Unit, onKeepMine: () -> Unit) {
    AlertDialog(
        onDismissRequest = onKeepMine,
        title = { Text(stringResource(R.string.store_update_modified_title)) },
        text = { Text(stringResource(R.string.store_update_modified_body)) },
        confirmButton = { TextButton(onClick = onSaveCopy) { Text(stringResource(R.string.store_update_save_copy)) } },
        dismissButton = { TextButton(onClick = onKeepMine) { Text(stringResource(R.string.store_update_keep_mine)) } },
    )
}
