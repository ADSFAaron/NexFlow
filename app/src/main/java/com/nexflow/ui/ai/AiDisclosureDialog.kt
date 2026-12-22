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
package com.nexflow.ui.ai

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nexflow.R

/**
 * Shown before the first message goes to a service (and again if the service changes): where the
 * conversation is sent and what in it leaves the phone. Credentials are hidden automatically;
 * the rest of a flow, and whatever the user types, is sent as it is, and this says so.
 *
 * An `AlertDialog` is its own window, which screenshot tests cannot capture, so it is checked
 * with Robolectric instead.
 */
@Composable
internal fun AiDisclosureDialog(disclosure: AiDisclosure, onAccept: () -> Unit, onDecline: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDecline,
        title = { Text(stringResource(R.string.ai_disclosure_title)) },
        text = { AiDisclosureText(disclosure) },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(R.string.ai_disclosure_accept)) } },
        dismissButton = { TextButton(onClick = onDecline) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** What the notice says for [disclosure]; its own function so it can be drawn without the dialog. */
@Composable
internal fun AiDisclosureText(disclosure: AiDisclosure) {
    Text(
        when (disclosure) {
            AiDisclosure.Gemini -> stringResource(R.string.ai_disclosure_gemini)
            AiDisclosure.OpenRouter -> stringResource(R.string.ai_disclosure_openrouter)
            is AiDisclosure.Custom -> stringResource(R.string.ai_disclosure_custom, disclosure.host)
        },
    )
}
