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

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.nexflow.R
import com.nexflow.data.store.StoreListing
import com.nexflow.ui.common.SettingsGroup
import com.nexflow.ui.common.SettingsItem
import java.util.Locale

/**
 * "Update available": what the new version changed, then each installed copy that is behind the store, with the setup fields
 * the new version added (answered here, before the update). With one copy the page's own button updates it; with several,
 * each has a tile for it.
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
    // Plain text on purpose, like the description: a stranger wrote it.
    val changes = state.meta?.let { StoreListing.pick(it.changelog, locale) }
    updates.forEachIndexed { index, copy ->
        SettingsGroup(
            title = if (index == 0) stringResource(R.string.store_update_title) else null,
            modifier = if (index == 0) Modifier else GroupGap,
        ) {
            if (index == 0 && changes != null) {
                item { shapes -> SettingsItem(shapes, title = stringResource(R.string.store_update_changes, storeVersion), summary = changes) }
            }
            item { shapes ->
                SettingsItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_update_copy, copy.name, copy.installedVersion, storeVersion),
                    summary = if (copy.newFields.isEmpty()) null else stringResource(R.string.store_update_new_fields),
                )
            }
            copy.newFields.forEach { field -> setupItem(field, state.setupValues[field.id].orEmpty(), locale) { onEditField(field.id) } }
            if (updates.size > 1) {
                item { shapes ->
                    SettingsItem(
                        shapes = shapes,
                        title = updateLabel(state, copy),
                        leading = { Icon(Icons.Outlined.Update, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                        enabled = state.canUpdate(copy),
                        onClick = { onUpdate(copy.flowId) },
                    )
                }
            }
        }
    }
}

@Composable
internal fun updateLabel(state: StoreDetailState, copy: CopyUpdate): String {
    val left = state.blank(copy.newFields)
    return when {
        state.updating == copy.flowId -> stringResource(R.string.store_updating)
        left > 0 -> stringResource(R.string.store_install_pending, left)
        else -> stringResource(R.string.store_update_action)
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
