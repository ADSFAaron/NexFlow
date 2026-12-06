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

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.data.store.StoreRevocationChecker

/**
 * What the flow's page says once the store withdrew it: red for `malicious` (it was switched
 * off), a plain notice for `broken`. It stays for as long as the flow is installed, so the
 * warning does not depend on having seen the notification.
 */
@Composable
fun StoreRevokedBanner(reason: String, modifier: Modifier = Modifier) {
    val malicious = reason == StoreRevocationChecker.MALICIOUS
    Surface(
        color = if (malicious) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        contentColor = if (malicious) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            stringResource(if (malicious) R.string.fd_store_revoked_malicious else R.string.fd_store_revoked_broken),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}

/** Asked before a flow the store withdrew as unsafe is switched back on. */
@Composable
fun ReenableWithdrawnDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.fd_store_reenable_title)) },
        text = { Text(stringResource(R.string.fd_store_reenable_body)) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.fd_store_reenable_confirm)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
