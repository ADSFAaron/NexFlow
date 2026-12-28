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
package com.nexflow.ui.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.nexflow.R

/** Longest answer the field accepts; far beyond typing, short of stalling the run that reads it. */
private const val MAX_ANSWER_LENGTH = 100_000

/**
 * The ASK_INPUT bottom sheet. Unlike a menu, a stray swipe or a tap outside must not throw away
 * what was typed: only Cancel and Back end the question.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InputSheet(
    request: MenuPickerBridge.Request.TextInput,
    onSubmit: (String) -> Unit,
    onCancel: () -> Unit,
) {
    // The cursor goes after what is already there, so typing adds to a default value or a draft.
    var field by remember(request) {
        val draft = MenuPickerBridge.draft(request)
        mutableStateOf(TextFieldValue(draft, TextRange(draft.length)))
    }
    ModalBottomSheet(
        onDismissRequest = onCancel,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        sheetGesturesEnabled = false,
        dragHandle = null,
        properties = ModalBottomSheetProperties(shouldDismissOnClickOutside = false),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        val focus = remember { FocusRequester() }
        InputSheetContent(
            flowName = request.flowName,
            title = request.title,
            field = field,
            numeric = request.numeric,
            onFieldChange = {
                field = if (it.text.length > MAX_ANSWER_LENGTH) it.copy(text = it.text.take(MAX_ANSWER_LENGTH)) else it
                MenuPickerBridge.updateDraft(request, field.text)
            },
            onSubmit = { onSubmit(field.text) },
            onCancel = onCancel,
            modifier = Modifier.imePadding(),
            fieldModifier = Modifier.focusRequester(focus),
        )
        // Inside the sheet's own window, so the field exists by the time focus is requested.
        LaunchedEffect(request) { focus.requestFocus() }
    }
}

@Composable
internal fun InputSheetContent(
    flowName: String,
    title: String,
    field: TextFieldValue,
    numeric: Boolean,
    onFieldChange: (TextFieldValue) -> Unit,
    onSubmit: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
) {
    // An empty answer is an answer for text; a number has to be one.
    val valid = !numeric || field.text.trim().toBigDecimalOrNull() != null
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, top = 20.dp, end = 16.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.padding(horizontal = 8.dp)) {
            Text(
                text = stringResource(R.string.ask_input_from_flow, flowName),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (title.isNotBlank()) {
                Text(text = title, style = MaterialTheme.typography.titleLarge)
            }
        }
        TextField(
            value = field,
            onValueChange = onFieldChange,
            modifier = fieldModifier.fillMaxWidth(),
            singleLine = numeric,
            maxLines = if (numeric) 1 else 6,
            keyboardOptions = if (numeric) {
                KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done)
            } else {
                KeyboardOptions.Default
            },
            keyboardActions = KeyboardActions(onDone = { if (valid) onSubmit() }),
            shape = RoundedCornerShape(20.dp),
            colors = TextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
            ),
        )
        Row(
            modifier = Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) }
            Button(onClick = onSubmit, enabled = valid) { Text(stringResource(R.string.action_ok)) }
        }
    }
}
