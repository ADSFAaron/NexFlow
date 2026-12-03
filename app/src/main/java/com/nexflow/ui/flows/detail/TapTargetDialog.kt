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
package com.nexflow.ui.flows.detail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.WindowKind
import kotlinx.coroutines.launch

@Composable
internal fun RecordTargetButton(onRecordTarget: () -> Unit, enabled: Boolean) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        androidx.compose.material3.Button(onClick = onRecordTarget, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.fd_record_target))
        }
        Text(
            stringResource(R.string.fd_record_target_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun TapTargetDialog(
    actionId: String,
    target: TargetSpec?,
    allowedPackages: List<String>,
    onSave: suspend (TargetSpec) -> Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onEditJson: (() -> Unit)? = null,
    /** Fills the target from a touch in the app — the way to calibrate without knowing its ID. */
    onRecordTarget: (() -> Unit)? = null,
) {
    val initialNode = target?.primary as? Locator.Node
    val editable = allowedPackages.isNotEmpty() && (
        target == null || (initialNode != null && initialNode.window == WindowKind.APP &&
            (initialNode.text == null || initialNode.text?.mode == TextMatchMode.EXACT))
    )
    var app by rememberSaveable(actionId) {
        mutableStateOf(initialNode?.packageName?.takeIf { it in allowedPackages } ?: allowedPackages.firstOrNull().orEmpty())
    }
    var resourceId by rememberSaveable(actionId) { mutableStateOf(initialNode?.resourceId.orEmpty()) }
    var text by rememberSaveable(actionId) { mutableStateOf(initialNode?.text?.value.orEmpty()) }
    var appMenuOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val defaultError = stringResource(R.string.fd_tap_target_save_failed)
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.fd_tap_target_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (onRecordTarget != null) {
                    RecordTargetButton(onRecordTarget, enabled = !saving)
                }
                if (editable) {
                    Text(stringResource(R.string.fd_tap_target_app), style = MaterialTheme.typography.labelMedium)
                    if (allowedPackages.size == 1) {
                        Text(app)
                    } else {
                        Box {
                            OutlinedButton(onClick = { appMenuOpen = true }, enabled = !saving) { Text(app) }
                            DropdownMenu(expanded = appMenuOpen, onDismissRequest = { appMenuOpen = false }) {
                                allowedPackages.forEach { packageName ->
                                    DropdownMenuItem(
                                        text = { Text(packageName) },
                                        onClick = {
                                            app = packageName
                                            appMenuOpen = false
                                        },
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = resourceId,
                        onValueChange = { resourceId = it },
                        label = { Text(stringResource(R.string.fd_tap_target_id)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !saving,
                    )
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text(stringResource(R.string.fd_tap_target_text)) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        enabled = !saving,
                    )
                    Text(stringResource(R.string.fd_tap_target_hint))
                } else {
                    Text(stringResource(R.string.fd_tap_target_unsupported))
                }
                if (onEditJson != null) {
                    TextButton(onClick = onEditJson, enabled = !saving) {
                        Text(stringResource(R.string.fd_typed_edit_json))
                    }
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (editable) {
                TextButton(
                    enabled = !saving && app in allowedPackages && (resourceId.isNotBlank() || text.isNotBlank()),
                    onClick = {
                        val node = (initialNode ?: Locator.Node(packageName = app)).copy(
                            packageName = app,
                            resourceId = resourceId.trim().takeIf(String::isNotEmpty),
                            text = text.takeIf(String::isNotBlank)?.let { TextMatch(TextMatchMode.EXACT, it) },
                        )
                        val edited = target?.copy(primary = node) ?: TargetSpec(node)
                        saving = true
                        failure = null
                        scope.launch {
                            try {
                                if (onSave(edited)) onDismiss() else failure = defaultError
                            } catch (error: IllegalArgumentException) {
                                failure = error.message ?: defaultError
                            } finally {
                                saving = false
                            }
                        }
                    },
                ) { Text(stringResource(R.string.action_save)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDelete, enabled = !saving) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
