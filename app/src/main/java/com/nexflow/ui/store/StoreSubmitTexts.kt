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
package com.nexflow.ui.store

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreExport.ScreenText
import com.nexflow.ui.flows.detail.config.info

/** One text the flow's screen steps look for or type, and what the author decided to do with it. */
data class SubmitText(
    val text: ScreenTexts.Text,
    /** Null until the author has said: nothing about a text on their screen is decided for them. */
    val choice: ScreenText? = null,
    val secret: Boolean = false,
    /** What the installer is asked, when [choice] is [ScreenText.ASK]. */
    val label: String = StoreExport.SCREEN_TEXT_LABEL,
    /** The steps still find everything without it, given the texts already left out. */
    val canRemove: Boolean = text.removable,
)

/** What the app calls each of these kinds of step; the name in the file for one this version does not know. */
internal fun actionLabels(context: Context, types: List<String>): List<String> =
    types.map { type -> runCatching { ActionType.valueOf(type).info(context).label }.getOrDefault(type) }

/** What a recording took from the author's screen. Only they can tell a button's name from a contact's. */
@Composable
internal fun ScreenTextsSection(
    state: StoreSubmitState,
    onChoice: (text: String, ScreenText) -> Unit,
    onPublishRest: () -> Unit,
    onSecret: (text: String, Boolean) -> Unit,
    onLabel: (text: String, String) -> Unit,
) {
    val separator = stringResource(R.string.store_screen_separator)
    if (state.apps.isNotEmpty()) {
        Text(stringResource(R.string.store_submit_apps, state.apps.joinToString(separator)), style = MaterialTheme.typography.bodyMedium)
    }
    if (state.texts.isEmpty()) return
    Text(stringResource(R.string.store_submit_texts_title), style = MaterialTheme.typography.titleMedium)
    Text(stringResource(R.string.store_submit_texts_intro), style = MaterialTheme.typography.bodyMedium)
    state.texts.forEach { TextCard(it, onChoice, onSecret, onLabel) }
    // Last, so that it is reached after the texts it speaks for; the marked ones are left to be answered.
    if (state.texts.any { it.choice == null && !it.text.likelyPersonal }) {
        OutlinedButton(onClick = onPublishRest, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.store_submit_texts_rest), textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun TextCard(
    item: SubmitText,
    onChoice: (String, ScreenText) -> Unit,
    onSecret: (String, Boolean) -> Unit,
    onLabel: (String, String) -> Unit,
) {
    val value = item.text.value
    val context = LocalContext.current
    Card(
        border = if (item.choice != null) null else BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // All of it, however long: this is what the author is asked to judge.
                Text(value, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (item.choice == null) {
                    Text(
                        stringResource(R.string.store_submit_undecided),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            val steps = actionLabels(context, item.text.uses.map { it.type }.distinct())
            Text(
                stringResource(R.string.store_submit_text_used, steps.joinToString(stringResource(R.string.store_screen_separator))),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (item.text.likelyPersonal) {
                Text(
                    stringResource(R.string.store_submit_text_personal),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            if (item.canRemove) {
                ChoiceRow(
                    selected = item.choice == ScreenText.REMOVE,
                    title = item.text.insteadOf?.let { stringResource(R.string.store_submit_text_remove_for, it) }
                        ?: stringResource(R.string.store_submit_text_remove),
                    hint = stringResource(R.string.store_submit_text_remove_hint),
                    onClick = { onChoice(value, ScreenText.REMOVE) },
                )
            }
            ChoiceRow(
                selected = item.choice == ScreenText.PUBLIC,
                title = stringResource(R.string.store_submit_text_public),
                hint = stringResource(R.string.store_submit_text_public_hint),
                onClick = { onChoice(value, ScreenText.PUBLIC) },
            )
            ChoiceRow(
                selected = item.choice == ScreenText.ASK,
                title = stringResource(R.string.store_submit_ask),
                hint = stringResource(R.string.store_submit_ask_hint),
                onClick = { onChoice(value, ScreenText.ASK) },
            )
            if (item.choice == ScreenText.ASK) {
                OutlinedTextField(
                    value = item.label,
                    onValueChange = { onLabel(value, it) },
                    label = { Text(stringResource(R.string.store_submit_label)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SwitchRow(stringResource(R.string.store_submit_secret), item.secret) { onSecret(value, it) }
            }
        }
    }
}

/** The phone the author tried it on, which is published with the flow; all but the language can be left out. */
@Composable
internal fun TestedOnSection(state: StoreSubmitState, onShareDevice: (Boolean) -> Unit) {
    val tested = state.testedOn ?: return
    Text(stringResource(R.string.store_submit_tested, testedOnText(tested, currentLocale())), style = MaterialTheme.typography.bodyMedium)
    Text(
        stringResource(R.string.store_submit_tested_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (state.device?.let { it.android != null || it.brand != null } == true) {
        SwitchRow(stringResource(R.string.store_submit_tested_device), state.shareDevice, onShareDevice)
    }
}
