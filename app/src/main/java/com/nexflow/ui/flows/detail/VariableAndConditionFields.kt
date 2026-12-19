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

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.DataObject
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.ui.common.NexExposedMenu
import com.nexflow.ui.common.NexMenu
import com.nexflow.ui.common.NexMenuItem

// ---------------------------------------------------------------------------
// Variable-aware inputs: insert menu + structured condition builder
// ---------------------------------------------------------------------------

/** Matches {{name}} references. Explicit \}\} escape per the known Android regex quirk. */
internal val VARIABLE_REF_REGEX = Regex("""\{\{([^}]+)\}\}""")

/** Comparison operators the interpreter understands, two-char first so parsing is unambiguous. */
private val CONDITION_OPERATORS = listOf("==", "!=", "<=", ">=", "<", ">")

private fun operatorLabel(op: String, context: Context): String = when (op) {
    "==" -> context.getString(R.string.op_equals)
    "!=" -> context.getString(R.string.op_not_equals)
    "<" -> context.getString(R.string.op_less)
    "<=" -> context.getString(R.string.op_less_equal)
    ">" -> context.getString(R.string.op_greater)
    ">=" -> context.getString(R.string.op_greater_equal)
    else -> op
}

/**
 * Splits an expression into (left, operator, right). Mirrors [FlowInterpreter]'s parser:
 * two-char operators win over their single-char prefixes, and an operator at index 0 is
 * ignored. No operator found -> the whole string is the left operand (a truthy check).
 */
internal fun parseCondition(expression: String): Triple<String, String, String> {
    val trimmed = expression.trim()
    for (op in CONDITION_OPERATORS) {
        val idx = trimmed.indexOf(op)
        if (idx > 0) {
            return Triple(
                trimmed.substring(0, idx).trim(),
                op,
                trimmed.substring(idx + op.length).trim(),
            )
        }
    }
    return Triple(trimmed, "==", "")
}

/** Rebuilds the interpreter expression. An empty right operand stores just the left. */
internal fun serializeCondition(left: String, op: String, right: String): String {
    val l = left.trim()
    val r = right.trim()
    return when {
        l.isEmpty() && r.isEmpty() -> ""
        r.isEmpty() -> l
        else -> "$l $op $r"
    }
}

/**
 * Outlined text field with a trailing "insert variable" menu. Selecting a variable drops
 * `{{name}}` at the caret (not blindly at the end), so the user never hand-types a name and
 * can't introduce a typo. The parent's [value] String stays the source of truth.
 */
@Composable
internal fun VariableInsertField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    availableVariables: List<String>,
    modifier: Modifier = Modifier,
    hint: String = "",
    multiline: Boolean = false,
    imeNext: Boolean = true,
    focusRequester: FocusRequester? = null,
) {
    var tfv by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    // Resync if the value is rewritten from outside (e.g. the condition builder re-parses).
    if (tfv.text != value) {
        tfv = TextFieldValue(value, TextRange(value.length))
    }
    var menuOpen by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = tfv,
        onValueChange = {
            tfv = it
            onValueChange(it.text)
        },
        label = { Text(label) },
        placeholder = if (hint.isNotBlank()) {
            { Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else null,
        keyboardOptions = KeyboardOptions(
            imeAction = if (imeNext) ImeAction.Next else ImeAction.Default,
        ),
        trailingIcon = if (availableVariables.isNotEmpty()) {
            {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            Icons.Outlined.DataObject,
                            contentDescription = stringResource(R.string.cfg_insert_variable),
                        )
                    }
                    NexMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        items = availableVariables.map { varName ->
                            NexMenuItem(
                                label = { VariableMenuLabel("{{$varName}}", isGlobalVariable(varName)) },
                                onClick = {
                                    val start = tfv.selection.min
                                    val end = tfv.selection.max
                                    val insert = "{{$varName}}"
                                    val newText = tfv.text.replaceRange(start, end, insert)
                                    tfv = TextFieldValue(newText, TextRange(start + insert.length))
                                    onValueChange(newText)
                                    menuOpen = false
                                },
                            )
                        },
                    )
                }
            }
        } else null,
        minLines = if (multiline) 3 else 1,
        maxLines = if (multiline) 5 else 1,
        modifier = modifier
            .fillMaxWidth()
            .let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
    )
}

/** Global variables are namespaced `g:name`; used to colour-code them apart from local ones. */
internal fun isGlobalVariable(name: String): Boolean = name.startsWith(FlowInterpreter.GLOBAL_PREFIX)

/**
 * One dropdown row for a variable, colour-coded: global variables (`g:name`) use the tertiary
 * colour + a globe icon, local ones the default text + a code icon.
 */
@Composable
private fun VariableMenuLabel(display: String, isGlobal: Boolean) {
    val color = if (isGlobal) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            if (isGlobal) Icons.Outlined.Public else Icons.Outlined.Code,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = color,
        )
        Text(display, color = color)
        if (isGlobal) {
            Text(
                stringResource(R.string.cfg_variable_global_tag),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.tertiary,
            )
        }
    }
}

/**
 * Free-text field for a variable *name* with a dropdown of existing local/global variables.
 * Picking one stores the bare name (`counter` or `g:shared`); typing a new *local* name is allowed
 * too, so SET_VARIABLE can still create one. A `g:` name must already exist — [isUndeclaredGlobal]
 * marks the typo case, which the engine refuses to run. Globals are colour-coded via
 * [VariableMenuLabel].
 */
@Composable
internal fun VariableNameField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    hint: String,
    knownVariables: List<String>,
    isUndeclaredGlobal: Boolean,
    focusRequester: FocusRequester?,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val isGlobal = isGlobalVariable(value)
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        placeholder = if (hint.isNotBlank()) {
            { Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else null,
        isError = isUndeclaredGlobal,
        supportingText = if (isUndeclaredGlobal) {
            { Text(stringResource(R.string.cfg_undeclared_global_field_error)) }
        } else null,
        singleLine = true,
        // Tint the entered name too, so the field itself reflects local vs global — except when
        // it's an unknown global, where the error styling has to win.
        colors = if (isGlobal && !isUndeclaredGlobal) {
            OutlinedTextFieldDefaults.colors(focusedTextColor = MaterialTheme.colorScheme.tertiary, unfocusedTextColor = MaterialTheme.colorScheme.tertiary)
        } else {
            OutlinedTextFieldDefaults.colors()
        },
        trailingIcon = if (knownVariables.isNotEmpty()) {
            {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(
                            Icons.Outlined.ArrowDropDown,
                            contentDescription = stringResource(R.string.cfg_pick_variable),
                        )
                    }
                    NexMenu(
                        expanded = menuOpen,
                        onDismissRequest = { menuOpen = false },
                        items = knownVariables.map { name ->
                            NexMenuItem(
                                label = { VariableMenuLabel(name, isGlobalVariable(name)) },
                                selected = name == value,
                                onClick = {
                                    onValueChange(name)
                                    menuOpen = false
                                },
                            )
                        },
                    )
                }
            }
        } else null,
        modifier = Modifier
            .fillMaxWidth()
            .let { if (focusRequester != null) it.focusRequester(focusRequester) else it },
    )
}

/**
 * Structured editor for an IF condition: `value A` [operator] `value B`. Both operands use
 * [VariableInsertField], and the operator is a dropdown — so the whole expression is built by
 * tapping, never by typing raw `{{x}} < y` strings. Serialized back to the interpreter format.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConditionBuilderField(
    label: String,
    expression: String,
    onExpressionChange: (String) -> Unit,
    availableVariables: List<String>,
) {
    val parsed = remember { parseCondition(expression) }
    var left by remember { mutableStateOf(parsed.first) }
    var op by remember { mutableStateOf(parsed.second) }
    var right by remember { mutableStateOf(parsed.third) }

    fun push() = onExpressionChange(serializeCondition(left, op, right))

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        VariableInsertField(
            value = left,
            onValueChange = { left = it; push() },
            label = stringResource(R.string.cfg_condition_value_a),
            availableVariables = availableVariables,
            imeNext = true,
        )
        OperatorDropdown(selected = op, onSelected = { op = it; push() })
        VariableInsertField(
            value = right,
            onValueChange = { right = it; push() },
            label = stringResource(R.string.cfg_condition_value_b),
            availableVariables = availableVariables,
            imeNext = false,
        )
        Text(
            stringResource(R.string.cfg_condition_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperatorDropdown(
    selected: String,
    onSelected: (String) -> Unit,
) {
    val context = LocalContext.current
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = "$selected    ${operatorLabel(selected, context)}",
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.cfg_condition_operator)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        NexExposedMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = CONDITION_OPERATORS.map { opt ->
                NexMenuItem(
                    text = "$opt    ${operatorLabel(opt, context)}",
                    selected = opt == selected,
                    onClick = {
                        onSelected(opt)
                        expanded = false
                    },
                )
            },
        )
    }
}

/**
 * Banner for a `g:` variable name that no global declares — a write to it fails the run, so this
 * (like [UnknownVariableWarning]) also disables Save.
 */
@Composable
internal fun UndeclaredGlobalWarning(names: List<String>) {
    WarningBanner(stringResource(R.string.cfg_undeclared_global_warning, names.joinToString("、")))
}

/** Banner listing {{variable}} references that don't match a known variable; blocks Save. */
@Composable
internal fun UnknownVariableWarning(unknownRefs: List<String>) {
    WarningBanner(
        stringResource(
            R.string.cfg_unknown_variable_warning,
            unknownRefs.joinToString("、") { "{{$it}}" },
        ),
    )
}

@Composable
private fun WarningBanner(message: String) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Icon(
                Icons.Outlined.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp),
            )
            Text(
                message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
        }
    }
}
