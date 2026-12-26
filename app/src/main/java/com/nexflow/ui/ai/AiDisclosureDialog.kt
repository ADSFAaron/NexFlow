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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
        // Scrolls: with a large font the list is taller than the room a dialog has.
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { AiDisclosureText(disclosure) } },
        confirmButton = { TextButton(onClick = onAccept) { Text(stringResource(R.string.ai_disclosure_accept)) } },
        dismissButton = { TextButton(onClick = onDecline) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * What the notice says for [disclosure], as a short list rather than a paragraph: it is a notice
 * people tap through, and a bulleted list with a bold heading over each group is read where a
 * block of sentences is not. Its own function so it can be drawn without the dialog window.
 *
 * Every service gets the same three groups (what is sent, what is hidden first, what goes as it
 * is); only the first line, naming where it goes, and a closing "Note" group differ.
 */
@Composable
internal fun AiDisclosureText(disclosure: AiDisclosure) {
    val destination = when (disclosure) {
        AiDisclosure.Gemini -> stringResource(R.string.ai_disclosure_to_gemini)
        AiDisclosure.OpenRouter -> stringResource(R.string.ai_disclosure_to_openrouter)
        is AiDisclosure.Custom -> stringResource(R.string.ai_disclosure_to_other, disclosure.host)
    }
    val notes = when (disclosure) {
        AiDisclosure.Gemini -> listOf(
            stringResource(R.string.ai_disclosure_note_gemini_free),
            stringResource(R.string.ai_disclosure_note_gemini_age),
        )
        AiDisclosure.OpenRouter -> listOf(stringResource(R.string.ai_disclosure_note_openrouter))
        is AiDisclosure.Custom -> emptyList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(destination, style = MaterialTheme.typography.bodyLarge)
        DisclosureGroup(
            title = stringResource(R.string.ai_disclosure_group_sent),
            items = listOf(
                stringResource(R.string.ai_disclosure_item_messages),
                stringResource(R.string.ai_disclosure_item_flow),
            ),
        )
        DisclosureGroup(
            title = stringResource(R.string.ai_disclosure_group_hidden),
            items = listOf(
                stringResource(R.string.ai_disclosure_item_secrets),
                stringResource(R.string.ai_disclosure_item_personal),
            ),
        )
        DisclosureGroup(
            title = stringResource(R.string.ai_disclosure_group_asis),
            items = listOf(stringResource(R.string.ai_disclosure_item_rest)),
        )
        if (notes.isNotEmpty()) {
            DisclosureGroup(title = stringResource(R.string.ai_disclosure_group_note), items = notes)
        }
    }
}

@Composable
private fun DisclosureGroup(title: String, items: List<String>) {
    // The indent follows the font size, so a large font does not push the dot into its text.
    val bulletWidth = with(LocalDensity.current) { 16.sp.toDp() }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.semantics { heading() },
        )
        items.forEach { item ->
            Row {
                // The dot is decoration; a screen reader should read the item, not "bullet".
                Text("•", modifier = Modifier.width(bulletWidth).clearAndSetSemantics {})
                Text(item, modifier = Modifier.weight(1f))
            }
        }
    }
}
