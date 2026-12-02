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
package com.nexflow.ui.logs

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.service.RunDiagnostic

@Composable
internal fun RunDiagnosticDialog(
    diagnostic: RunDiagnostic,
    onDismiss: () -> Unit,
    onExport: () -> Unit,
) {
    val files = remember(diagnostic) {
        diagnostic.entries.mapValues { (_, text) -> text.lineSequence().flatMap { it.chunked(512).asSequence() }.toList() }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.run_diag_export)) },
        text = {
            Column {
                Text(stringResource(R.string.run_diag_contents))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    for ((name, lines) in files) {
                        item { Text(name, style = MaterialTheme.typography.titleSmall) }
                        items(lines) { line ->
                            Text(line, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onExport) { Text(stringResource(R.string.run_diag_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
