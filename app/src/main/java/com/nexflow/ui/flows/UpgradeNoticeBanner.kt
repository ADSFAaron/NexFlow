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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R

/**
 * Shown once after an update converted stored flows. It matters mostly for backups: a .flow file
 * exported by an earlier version can no longer be imported.
 */
@Composable
internal fun UpgradeNoticeBanner(
    count: Int,
    onBackup: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    NoticeBanner(pluralStringResource(R.plurals.flows_upgraded_banner, count, count), onBackup, onDismiss, modifier)
}

/** Shown, until dismissed, to someone with a few flows and no backup of them. */
@Composable
internal fun BackupHintBanner(onBackup: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    NoticeBanner(stringResource(R.string.backup_hint_banner), onBackup, onDismiss, modifier)
}

@Composable
private fun NoticeBanner(text: String, onBackup: () -> Unit, onDismiss: () -> Unit, modifier: Modifier) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(end = 8.dp))
            Row(modifier = Modifier.align(Alignment.End)) {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) }
                TextButton(onClick = onBackup) { Text(stringResource(R.string.backup_action)) }
            }
        }
    }
}
