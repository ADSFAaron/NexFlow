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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VerticalAlignTop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nexflow.ui.common.DiscardChangesDialog
import com.nexflow.R
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.locators
import com.nexflow.core.flowschema.targetOf
import com.nexflow.ui.common.NexMenu
import com.nexflow.ui.common.NexMenuItem
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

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

/** One way of finding the element, and whether a run should try it. */
internal data class LocatorChoice(val locator: Locator, val enabled: Boolean)

/**
 * The locators to save from [choices] and an optional manually entered one, which goes first:
 * whatever was typed is what the user means now. Null when nothing would be left to find it by.
 */
internal fun editedTarget(choices: List<LocatorChoice>, manual: Locator.Node?, occurrence: Int?): TargetSpec? =
    targetOf(listOfNotNull(manual) + choices.filter { it.enabled }.map { it.locator }, occurrence)

private val choicesSaver = Saver<List<LocatorChoice>, String>(
    save = { choices ->
        Json.encodeToString(ListSerializer(Locator.serializer()), choices.map { it.locator }) + "\n" +
            choices.joinToString("") { if (it.enabled) "1" else "0" }
    },
    restore = { saved ->
        val (locators, flags) = saved.split("\n", limit = 2)
        Json.decodeFromString(ListSerializer(Locator.serializer()), locators)
            .mapIndexed { i, locator -> LocatorChoice(locator, flags.getOrNull(i) != '0') }
    },
)

/**
 * Where a screen step acts, and how a run finds it. Each recorded way of finding the element is
 * listed in the order a run tries them, in words; the user can switch ways off, move one to the
 * front, try the result on the live screen, record a new touch, or type an ID or text.
 */
@Composable
internal fun TargetDialog(
    actionId: String,
    title: String,
    target: TargetSpec?,
    allowedPackages: List<String>,
    /** Still waiting for calibration: saving the target as it is confirms it. */
    pending: Boolean,
    onSave: suspend (TargetSpec) -> Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onEditJson: (() -> Unit)? = null,
    /** Fills the target from a touch in the app — the way to calibrate without knowing its ID. */
    onRecordTarget: (() -> Unit)? = null,
    /** Shows what the edited target finds on the live screen; null when the service is off. */
    onPreview: ((TargetSpec) -> Unit)? = null,
) {
    val context = LocalContext.current
    val original = remember(actionId, target) { target?.locators.orEmpty().map { LocatorChoice(it, true) } }
    var choices by rememberSaveable(actionId, target, stateSaver = choicesSaver) { mutableStateOf(original) }
    var manualOpen by rememberSaveable(actionId) { mutableStateOf(target == null) }
    var app by rememberSaveable(actionId) {
        mutableStateOf(target?.primary?.packageName?.takeIf { it in allowedPackages } ?: allowedPackages.firstOrNull().orEmpty())
    }
    var resourceId by rememberSaveable(actionId) { mutableStateOf("") }
    var text by rememberSaveable(actionId) { mutableStateOf("") }
    var appMenuOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable(actionId) { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    val defaultError = stringResource(R.string.fd_tap_target_save_failed)
    val needOne = stringResource(R.string.fd_target_need_one)
    val scope = rememberCoroutineScope()

    val manual = if (manualOpen && app in allowedPackages && (resourceId.isNotBlank() || text.isNotBlank())) {
        Locator.Node(
            packageName = app,
            resourceId = resourceId.trim().takeIf(String::isNotEmpty),
            text = text.takeIf(String::isNotBlank)?.let { TextMatch(TextMatchMode.EXACT, it) },
        )
    } else null
    val edited = editedTarget(choices, manual, target?.occurrence)

    AlertDialog(
        onDismissRequest = {
            val changed = choices != original || resourceId.isNotBlank() || text.isNotBlank()
            if (saving) Unit else if (changed) confirmDiscard = true else onDismiss()
        },
        title = { Text(title) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (choices.isNotEmpty()) {
                    Text(stringResource(R.string.fd_target_match_title), style = MaterialTheme.typography.labelLarge)
                    choices.forEachIndexed { index, choice ->
                        // The whole row toggles, so the checkbox is announced with its description.
                        Row(
                            Modifier.toggleable(
                                value = choice.enabled,
                                enabled = !saving,
                                role = Role.Checkbox,
                                onValueChange = { on ->
                                    val next = choices.toMutableList().also { it[index] = choice.copy(enabled = on) }
                                    if (next.none { it.enabled } && manual == null) {
                                        failure = needOne
                                    } else {
                                        failure = null
                                        choices = next
                                    }
                                },
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = choice.enabled, enabled = !saving, onCheckedChange = null)
                            Text(
                                "${index + 1}. ${TargetText.locator(context, choice.locator)}",
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (choice.enabled) MaterialTheme.colorScheme.onSurface
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (index > 0) {
                                IconButton(
                                    enabled = !saving,
                                    onClick = { choices = listOf(choice) + choices.filterIndexed { i, _ -> i != index } },
                                ) {
                                    Icon(Icons.Outlined.VerticalAlignTop, stringResource(R.string.fd_target_move_up))
                                }
                            }
                        }
                    }
                    Text(
                        stringResource(R.string.fd_target_match_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onPreview != null && edited != null) {
                    OutlinedButton(onClick = { onPreview(edited) }, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.fd_target_preview))
                    }
                    Text(
                        stringResource(R.string.fd_target_preview_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onRecordTarget != null) {
                    RecordTargetButton(onRecordTarget, enabled = !saving)
                }
                if (allowedPackages.isNotEmpty()) {
                    if (!manualOpen) {
                        TextButton(onClick = { manualOpen = true }, enabled = !saving) {
                            Text(stringResource(R.string.fd_target_manual))
                        }
                    } else {
                        Text(stringResource(R.string.fd_tap_target_app), style = MaterialTheme.typography.labelMedium)
                        if (allowedPackages.size == 1) {
                            Text(app)
                        } else {
                            Box {
                                OutlinedButton(onClick = { appMenuOpen = true }, enabled = !saving) { Text(app) }
                                NexMenu(
                                    expanded = appMenuOpen,
                                    onDismissRequest = { appMenuOpen = false },
                                    items = allowedPackages.map { packageName ->
                                        NexMenuItem(
                                            text = packageName,
                                            selected = packageName == app,
                                            onClick = {
                                                app = packageName
                                                appMenuOpen = false
                                            },
                                        )
                                    },
                                )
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
                    }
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
            TextButton(
                // Nothing to save until the target is complete and differs from the stored one.
                enabled = !saving && edited != null && (edited != target || pending),
                onClick = {
                    val chosen = edited ?: return@TextButton
                    saving = true
                    failure = null
                    scope.launch {
                        try {
                            if (onSave(chosen)) onDismiss() else failure = defaultError
                        } catch (error: IllegalArgumentException) {
                            failure = error.message ?: defaultError
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDelete, enabled = !saving) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.action_cancel)) }
        },
    )

    if (confirmDiscard) DiscardChangesDialog(onKeep = { confirmDiscard = false }, onDiscard = onDismiss)
}
