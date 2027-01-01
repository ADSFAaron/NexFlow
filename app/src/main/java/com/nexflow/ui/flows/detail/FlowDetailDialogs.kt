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

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nexflow.ui.common.DiscardChangesDialog
import com.nexflow.R
import com.nexflow.data.MenuOption
import com.nexflow.data.isValidAnswer
import com.nexflow.data.isValidVariableName
import com.nexflow.data.storedValue
import com.nexflow.ui.common.valueHintRes
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.Variable
import com.nexflow.ui.common.FlowIconPickerDialog
import com.nexflow.ui.common.FlowIcons
import com.nexflow.ui.flows.detail.config.kind
import com.nexflow.ui.flows.detail.config.info
import kotlinx.coroutines.delay

// The small modal dialogs of the flow detail page: step debugging, the dialogs that edit a
// variable, a menu or the flow's own name and icon, and the button row they share. The big
// per-step editor is ConfigDialog.

@Composable
internal fun DebugStepDialog(
    actions: List<Action>,
    selectingBreakpoints: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Set<String>) -> Unit,
) {
    val context = LocalContext.current
    var selected by rememberSaveable { mutableStateOf<List<String>>(emptyList()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(if (selectingBreakpoints) R.string.run_debug_breakpoints else R.string.run_debug_run_to))
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(actions, key = { it.id }) { action ->
                    ListItem(
                        headlineContent = { Text(action.kind.info(context).label) },
                        supportingContent = { Text(action.id) },
                        trailingContent = if (selectingBreakpoints) {
                            {
                                Checkbox(checked = action.id in selected, onCheckedChange = { checked ->
                                    selected = if (checked) selected + action.id else selected - action.id
                                })
                            }
                        } else null,
                        modifier = if (selectingBreakpoints) Modifier else Modifier.clickable {
                            onConfirm(setOf(action.id))
                        },
                    )
                }
            }
        },
        confirmButton = {
            if (selectingBreakpoints) {
                TextButton(onClick = { onConfirm(selected.toSet()) }) {
                    Text(stringResource(R.string.run_debug_start))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * The whole button row of an edit dialog, passed as AlertDialog's confirmButton with no
 * dismissButton: Delete at the start, Cancel and Save at the end.
 *
 * AlertDialog lays its two slots out end-aligned with its own 8dp gap, so Delete squeezed into
 * the dismiss slot sat flush against Cancel at a different spacing from Cancel–Save — one slip
 * from the button that keeps the item. Here the row spans the dialog and Delete is pushed to the
 * far side, out of reach of a reflex tap on Cancel. Without [onDelete] (adding something new)
 * the row is just Cancel and Save, where AlertDialog would have put them.
 */
@Composable
internal fun EditDialogButtons(
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    confirm: @Composable () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) {
            TextButton(
                onClick = onDelete,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text(stringResource(R.string.action_delete)) }
        }
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        // AlertDialog's own gap between its two buttons.
        Spacer(Modifier.width(8.dp))
        confirm()
    }
}

/** A condition of a type this build does not know: say so, and let it be deleted. */
@Composable
internal fun UnsupportedConditionDialog(typeId: String, onDelete: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.ErrorOutline, contentDescription = null) },
        title = { Text(typeId) },
        text = { Text(stringResource(R.string.cnd_unsupported)) },
        // Same layout as the edit dialogs: Delete at the start, apart from Close.
        confirmButton = {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(
                    onClick = onDelete,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text(stringResource(R.string.action_delete)) }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Dedicated dialog for creating / editing a Show Menu block
// ---------------------------------------------------------------------------

@Composable
internal fun ShowMenuConfigDialog(
    initialTitle: String,
    initialOptions: List<String>,
    onConfirm: (title: String, options: List<MenuOption>) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    var title by rememberSaveable { mutableStateOf(initialTitle) }
    val options = rememberSaveable(
        saver = listSaver<MutableState<List<String>>, String>(
            save = { it.value },
            restore = { mutableStateOf(it) },
        ),
    ) { mutableStateOf(initialOptions) }
    // Which of [initialOptions] each row started as, -1 for one added here. Kept beside the texts so
    // a branch's steps stay with its row when rows above it are removed.
    val origins = rememberSaveable(
        saver = listSaver<MutableState<List<Int>>, Int>(
            save = { it.value },
            restore = { mutableStateOf(it) },
        ),
    ) { mutableStateOf(initialOptions.indices.toList()) }

    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    // A run picks the branch by its text, so two alike would always open the first.
    val texts = options.value.map { it.trim() }
    val isValid = texts.size >= 2 && texts.all { it.isNotBlank() } && texts.distinct().size == texts.size

    val titleFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(100)
        titleFocusRequester.requestFocus()
        keyboardController?.show()
    }

    AlertDialog(
        onDismissRequest = {
            if (title != initialTitle || options.value != initialOptions) confirmDiscard = true else onDismiss()
        },
        title = { Text(stringResource(R.string.fd_show_menu)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.fd_prompt_title)) },
                    placeholder = { Text(stringResource(R.string.fd_menu_title_placeholder), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(titleFocusRequester),
                )
                Text(
                    stringResource(R.string.fd_menu_options),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val duplicateNote: @Composable () -> Unit = { Text(stringResource(R.string.fd_menu_duplicate)) }
                options.value.forEachIndexed { idx, opt ->
                    val repeated = opt.isNotBlank() && texts.count { it == opt.trim() } > 1
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OutlinedTextField(
                            value = opt,
                            onValueChange = { newVal ->
                                val updated = options.value.toMutableList()
                                updated[idx] = newVal
                                options.value = updated
                            },
                            label = { Text(stringResource(R.string.fd_option_n, idx + 1)) },
                            isError = repeated,
                            supportingText = duplicateNote.takeIf { repeated },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                val updated = options.value.toMutableList()
                                updated.removeAt(idx)
                                options.value = updated
                                origins.value = origins.value.filterIndexed { i, _ -> i != idx }
                            },
                            enabled = options.value.size > 2,
                        ) {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = stringResource(R.string.fd_remove_option),
                                tint = if (options.value.size > 2) MaterialTheme.colorScheme.error
                                       else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
                TextButton(
                    onClick = {
                        options.value = options.value + ""
                        origins.value = origins.value + -1
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.fd_add_option))
                }
            }
        },
        confirmButton = {
            EditDialogButtons(onDismiss = onDismiss, onDelete = onDelete) {
                TextButton(
                    onClick = {
                        val rows = options.value.zip(origins.value) { text, origin ->
                            MenuOption(text.trim(), origin.takeIf { it >= 0 })
                        }
                        onConfirm(title.trim(), rows)
                    },
                    enabled = isValid,
                ) { Text(stringResource(R.string.action_save)) }
            }
        },
    )

    if (confirmDiscard) DiscardChangesDialog(onKeep = { confirmDiscard = false }, onDiscard = onDismiss)
}

// ---------------------------------------------------------------------------
// Variable editor dialog
// ---------------------------------------------------------------------------

@Composable
internal fun VariableDialog(
    variable: Variable,
    existingNames: List<String>,
    onConfirm: (Variable) -> Unit,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    /** Names the steps and triggers already fill in; renaming onto one would merge the two. */
    producedNames: List<String> = emptyList(),
) {
    val isNew = variable.name.isBlank()
    var name by rememberSaveable { mutableStateOf(variable.name) }
    var value by rememberSaveable { mutableStateOf(variable.defaultValue) }
    var askOnRun by rememberSaveable { mutableStateOf(variable.askOnRun) }
    var prompt by rememberSaveable { mutableStateOf(variable.prompt.orEmpty()) }

    val trimmedName = name.trim()
    // Only a name being changed is judged: one already stored stays editable as it is.
    val renamed = trimmedName != variable.name
    val nameTaken = renamed && (trimmedName in existingNames || (!isNew && trimmedName in producedNames))
    val nameInvalid = renamed && !isValidVariableName(trimmedName)
    val valueInvalid = !isValidAnswer(variable.type, value)

    val nameFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (isNew) {
            delay(100)
            nameFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (isNew) stringResource(R.string.fd_new_variable) else stringResource(R.string.fd_edit_variable)) },
        text = {
            // Scrolls: in landscape or at a large font size the fields do not fit, and without it
            // they were squeezed on top of each other.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_name)) },
                    singleLine = true,
                    isError = nameTaken || nameInvalid,
                    supportingText = {
                        Text(
                            when {
                                nameTaken -> stringResource(R.string.fd_var_name_taken)
                                nameInvalid -> stringResource(R.string.fd_var_name_invalid)
                                else -> stringResource(R.string.fd_var_name_hint, trimmedName)
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth().focusRequester(nameFocusRequester),
                )
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it },
                    label = { Text(stringResource(R.string.fd_default_value)) },
                    isError = valueInvalid,
                    supportingText = variable.type.valueHintRes?.takeIf { valueInvalid }?.let { hint ->
                        { Text(stringResource(hint)) }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = askOnRun, role = Role.Switch, onValueChange = { askOnRun = it }),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.fd_var_ask_on_run))
                        Text(
                            stringResource(R.string.fd_var_ask_on_run_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = askOnRun, onCheckedChange = null)
                }
                if (askOnRun) {
                    OutlinedTextField(
                        value = prompt,
                        onValueChange = { prompt = it.take(100) },
                        label = { Text(stringResource(R.string.fd_var_prompt)) },
                        placeholder = { Text(trimmedName) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            EditDialogButtons(onDismiss = onDismiss, onDelete = onDelete) {
                TextButton(
                    onClick = {
                        onConfirm(Variable(
                            trimmedName, variable.type, storedValue(variable.type, value),
                            askOnRun = askOnRun,
                            prompt = prompt.trim().takeIf { askOnRun && it.isNotEmpty() },
                        ))
                    },
                    enabled = trimmedName.isNotBlank() && !nameTaken && !nameInvalid && !valueInvalid,
                ) { Text(stringResource(R.string.action_save)) }
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Edit Flow dialog — name, description, icon and color
// ---------------------------------------------------------------------------

@Composable
internal fun EditFlowDialog(
    initialName: String,
    initialDescription: String,
    initialIcon: String?,
    initialIconColor: String?,
    onConfirm: (name: String, description: String, icon: String, iconColor: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(initialName) }
    var description by rememberSaveable { mutableStateOf(initialDescription) }
    var icon by rememberSaveable { mutableStateOf(initialIcon ?: FlowIcons.DEFAULT_KEY) }
    var iconColor by rememberSaveable {
        mutableStateOf(initialIconColor ?: FlowIcons.colorPalette.first())
    }
    var showIconPicker by rememberSaveable { mutableStateOf(false) }

    if (showIconPicker) {
        FlowIconPickerDialog(
            initialIcon = icon,
            initialColor = iconColor,
            onConfirm = { newIcon, newColor ->
                icon = newIcon
                iconColor = newColor
                showIconPicker = false
            },
            onDismiss = { showIconPicker = false },
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.fd_edit_flow_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { showIconPicker = true }
                        .padding(vertical = 4.dp),
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(48.dp)
                            .background(
                                FlowIcons.color(iconColor) ?: MaterialTheme.colorScheme.primary,
                                CircleShape,
                            ),
                    ) {
                        Icon(
                            FlowIcons.vector(icon),
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(stringResource(R.string.fd_icon), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.fd_tap_to_customize),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.field_description_optional)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim(), description.trim(), icon, iconColor) },
                enabled = name.isNotBlank(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
