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
package com.nexflow.ui.globalvars

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.nexflow.R
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.data.isValidAnswer
import com.nexflow.data.storedValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import com.nexflow.ui.common.NexExposedMenu
import com.nexflow.ui.common.NexMenuItem
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsTopAppBar
import com.nexflow.ui.common.labelRes
import com.nexflow.ui.common.valueHintRes

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun GlobalVariablesScreen(
    onBack: () -> Unit,
    vm: GlobalVariablesViewModel = hiltViewModel(),
) {
    val variables by vm.variables.collectAsState()
    // The name of the variable being edited; null = no dialog, blank = "add new". Saved, so the
    // dialog is still there after the phone is turned or unfolded.
    var editingName by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = editingName?.let { name ->
        if (name.isEmpty()) GlobalVariable("", VariableType.STRING, "", "") else variables.find { it.name == name }
    }
    val existingNames = remember(variables) { variables.map { it.name } }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current

    // As with flows: deleting is immediate, with an Undo.
    val deleteWithUndo: (GlobalVariable) -> Unit = { variable ->
        vm.delete(variable.name)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = resources.getString(R.string.snackbar_deleted, variable.name),
                actionLabel = resources.getString(R.string.action_undo),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) vm.restore(variable)
        }
    }

    // Renaming changes flows this page does not show, so say that it did.
    LaunchedEffect(vm, resources) {
        vm.flowsUpdated.collect { count ->
            snackbarHostState.showSnackbar(resources.getQuantityString(R.plurals.gv_flows_updated, count, count))
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = SettingsDefaults.pageColor,
        topBar = { SettingsTopAppBar(stringResource(R.string.gv_title), scrollBehavior, onBack = onBack) },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { editingName = "" },
                // The button hides its text from TalkBack; the icon's description is its name.
                icon = { Icon(Icons.Outlined.Add, contentDescription = stringResource(R.string.gv_add)) },
                text = { Text(stringResource(R.string.gv_add)) },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                // Clear of the extended FAB, so the last variable's delete button stays reachable.
                bottom = innerPadding.calculateBottomPadding() + 96.dp,
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            item { Intro() }

            if (variables.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.gv_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        // Same inset as the intro above it, so the two blocks of text line up.
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }

            // One group of tiles, as in Settings; lazily, so each tile takes its shape from its
            // index here rather than through SettingsGroup.
            itemsIndexed(variables, key = { _, v -> v.name }) { index, variable ->
                SegmentedListItem(
                    onClick = { editingName = variable.name },
                    shapes = ListItemDefaults.segmentedShapes(index = index, count = variables.size),
                    colors = SettingsDefaults.itemColors(),
                    modifier = Modifier
                        .padding(horizontal = 16.dp)
                        .padding(top = if (index == 0) 8.dp else ListItemDefaults.SegmentedGap),
                    content = { Text("{{${FlowInterpreter.GLOBAL_PREFIX}${variable.name}}}", fontFamily = FontFamily.Monospace) },
                    supportingContent = {
                        Text(
                            stringResource(
                                R.string.gv_row_values,
                                variable.currentValue.ifBlank { "—" },
                                variable.defaultValue.ifBlank { "—" },
                            ),
                        )
                    },
                    leadingContent = { Icon(Icons.Outlined.Public, contentDescription = null) },
                    trailingContent = {
                        IconButton(onClick = { deleteWithUndo(variable) }) {
                            Icon(
                                Icons.Outlined.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                            )
                        }
                    },
                )
            }
        }
    }

    editing?.let { variable ->
        GlobalVariableDialog(
            variable = variable,
            existingNames = existingNames,
            onConfirm = { updated ->
                vm.save(originalName = variable.name.ifBlank { null }, variable = updated)
                editingName = null
            },
            onReset = { vm.resetToDefault(variable) },
            onDismiss = { editingName = null },
        )
    }
}

/**
 * What global variables are, at the top of the page in plain text — the way Android's own
 * settings pages open with an explanation, rather than as a coloured card that reads as an alert.
 */
@Composable
private fun Intro() {
    Text(
        stringResource(R.string.gv_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GlobalVariableDialog(
    variable: GlobalVariable,
    existingNames: List<String>,
    onConfirm: (GlobalVariable) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    val isNew = variable.name.isBlank()
    var name by rememberSaveable { mutableStateOf(variable.name) }
    var type by rememberSaveable { mutableStateOf(variable.type) }
    var defaultValue by rememberSaveable { mutableStateOf(variable.defaultValue) }

    // Same as the new-flow dialog: a dialog opened to type in should already be waiting for
    // typing. The delay is what makes it stick — the dialog's own window has to be attached
    // before it can take focus, so an immediate request is dropped on the floor.
    val nameFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(isNew) {
        // Only when creating: opening an existing variable to read its value shouldn't shove
        // the keyboard over half the dialog.
        if (isNew) {
            delay(100)
            nameFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val trimmedName = name.trim()
    val nameTaken = trimmedName != variable.name && trimmedName in existingNames
    // Global names live in a {{g:name}} token, so keep them token-safe (no braces / colons / spaces).
    val nameValid = trimmedName.isNotEmpty() && trimmedName.matches(Regex("[A-Za-z0-9_]+"))
    // A global may start empty; anything typed has to suit its type.
    val valueInvalid = defaultValue.isNotBlank() && !isValidAnswer(type, defaultValue)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) stringResource(R.string.gv_new) else stringResource(R.string.gv_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_name)) },
                    singleLine = true,
                    isError = trimmedName.isNotEmpty() && (!nameValid || nameTaken),
                    supportingText = {
                        Text(
                            when {
                                nameTaken -> stringResource(R.string.fd_var_name_taken)
                                trimmedName.isNotEmpty() && !nameValid -> stringResource(R.string.gv_name_invalid)
                                else -> stringResource(
                                    R.string.gv_name_hint,
                                    "${FlowInterpreter.GLOBAL_PREFIX}${trimmedName.ifBlank { "name" }}",
                                )
                            },
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(nameFocusRequester),
                )
                TypeDropdown(selected = type, onSelected = { type = it })
                OutlinedTextField(
                    value = defaultValue,
                    onValueChange = { defaultValue = it },
                    label = { Text(stringResource(R.string.fd_default_value)) },
                    singleLine = true,
                    isError = valueInvalid,
                    supportingText = type.valueHintRes?.takeIf { valueInvalid }?.let { hint ->
                        { Text(stringResource(hint)) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (!isNew) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AssistChip(
                            onClick = onReset,
                            label = { Text(stringResource(R.string.gv_reset_to_default)) },
                        )
                        Text(
                            stringResource(R.string.gv_current_value, variable.currentValue.ifBlank { "—" }),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val value = if (defaultValue.isBlank()) defaultValue else storedValue(type, defaultValue)
                    onConfirm(
                        GlobalVariable(
                            name = trimmedName,
                            type = type,
                            defaultValue = value,
                            // New vars start at their default; edits keep the running value.
                            currentValue = if (isNew) value else variable.currentValue,
                        ),
                    )
                },
                enabled = nameValid && !nameTaken && !valueInvalid,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TypeDropdown(
    selected: VariableType,
    onSelected: (VariableType) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = stringResource(selected.labelRes),
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.gv_type)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        NexExposedMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = VariableType.entries.map { option ->
                NexMenuItem(
                    text = stringResource(option.labelRes),
                    selected = option == selected,
                    onClick = {
                        onSelected(option)
                        expanded = false
                    },
                )
            },
        )
    }
}
