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
package com.nexflow.ui.flows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.data.askedVariables
import com.nexflow.data.isValidAnswer

/**
 * Asks for the values a flow wants on every manual run, pre-filled with the last answers.
 * One dialog for every variable, so a run is still one confirmation.
 */
@Composable
internal fun AskVariablesDialog(
    flow: Flow,
    onRun: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val asked = flow.askedVariables
    val answers = rememberSaveable(flow.id, saver = answersSaver) {
        mutableStateMapOf<String, String>().apply { asked.forEach { put(it.name, it.defaultValue) } }
    }
    val valid = asked.all { isValidAnswer(it.type, answers[it.name].orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(flow.name) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                asked.forEach { variable ->
                    val value = answers[variable.name].orEmpty()
                    OutlinedTextField(
                        value = value,
                        onValueChange = { answers[variable.name] = it },
                        label = { Text(variable.prompt?.takeIf { it.isNotBlank() } ?: variable.name) },
                        isError = !isValidAnswer(variable.type, value),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onRun(answers.toMap()) }) {
                Text(stringResource(R.string.action_run))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

private val answersSaver = mapSaver(
    save = { it.toMap() },
    restore = { saved -> mutableStateMapOf<String, String>().apply { saved.forEach { (k, v) -> put(k, v as String) } } },
)
