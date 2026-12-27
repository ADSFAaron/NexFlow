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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.StoreExport.ScreenText
import com.nexflow.ui.common.SettingsGroup
import com.nexflow.ui.common.SettingsGroupTitle
import com.nexflow.ui.common.SettingsItem
import com.nexflow.ui.common.SettingsRadioItem
import com.nexflow.ui.common.SettingsSwitchItem
import com.nexflow.ui.flows.detail.config.info

/** One text the flow's screen steps look for or type, and what the author decided to do with it. */
data class SubmitText(
    val text: ScreenTexts.Text,
    /** Null until the author has said: nothing about a text on their screen is decided for them. */
    val choice: ScreenText? = null,
    val secret: Boolean = false,
    /**
     * What the installer is asked, when [choice] is [ScreenText.ASK]. Left for the author to write: no
     * wording of ours could tell a stranger which text on which screen is meant.
     */
    val label: String = "",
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
    if (state.apps.isNotEmpty()) {
        SettingsGroup(title = stringResource(R.string.store_submit_review_public)) {
            item { shapes ->
                SettingsItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_submit_apps),
                    summary = state.apps.joinToString(stringResource(R.string.store_screen_separator)),
                )
            }
        }
    }
    if (state.texts.isEmpty()) return
    SettingsGroupTitle(stringResource(R.string.store_submit_texts_title), modifier = Modifier.padding(horizontal = 16.dp))
    StepIntro(stringResource(R.string.store_submit_texts_intro))
    state.texts.forEach { TextGroup(it, onChoice, onSecret, onLabel) }
    // Last, so that it is reached after the texts it speaks for; the marked ones are left to be answered.
    if (state.texts.any { it.choice == null && !it.text.likelyPersonal }) {
        SettingsGroup(title = null, modifier = GroupGap) {
            item { shapes ->
                SettingsItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_submit_texts_rest),
                    leading = { Icon(Icons.Outlined.DoneAll, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = onPublishRest,
                )
            }
        }
    }
}

@Composable
private fun TextGroup(
    item: SubmitText,
    onChoice: (String, ScreenText) -> Unit,
    onSecret: (String, Boolean) -> Unit,
    onLabel: (String, String) -> Unit,
) {
    val value = item.text.value
    val context = LocalContext.current
    SettingsGroup(title = null, modifier = GroupGap.selectableGroup()) {
        item { shapes ->
            val steps = actionLabels(context, item.text.uses.map { it.type }.distinct())
            SettingsItem(
                shapes = shapes,
                // All of it, however long: this is what the author is asked to judge.
                title = value,
                summary = stringResource(R.string.store_submit_text_used, steps.joinToString(stringResource(R.string.store_screen_separator))),
                trailing = { AnswerMark(item.choice != null) },
            )
        }
        if (item.text.likelyPersonal) {
            item { shapes -> NoticeItem(shapes, stringResource(R.string.store_submit_text_personal), error = true) }
        }
        if (item.canRemove) {
            item { shapes ->
                SettingsRadioItem(
                    shapes = shapes,
                    title = item.text.insteadOf?.let { stringResource(R.string.store_submit_text_remove_for, it) }
                        ?: stringResource(R.string.store_submit_text_remove),
                    summary = stringResource(R.string.store_submit_text_remove_hint),
                    selected = item.choice == ScreenText.REMOVE,
                    onClick = { onChoice(value, ScreenText.REMOVE) },
                )
            }
        }
        item { shapes ->
            SettingsRadioItem(
                shapes = shapes,
                title = stringResource(R.string.store_submit_text_public),
                summary = stringResource(R.string.store_submit_text_public_hint),
                selected = item.choice == ScreenText.PUBLIC,
                onClick = { onChoice(value, ScreenText.PUBLIC) },
            )
        }
        item { shapes ->
            SettingsRadioItem(
                shapes = shapes,
                title = stringResource(R.string.store_submit_ask),
                summary = stringResource(R.string.store_submit_text_ask_hint),
                selected = item.choice == ScreenText.ASK,
                onClick = { onChoice(value, ScreenText.ASK) },
            )
        }
        if (item.choice == ScreenText.ASK) {
            questionItems(
                item.label,
                { onLabel(value, it) },
                item.secret,
                { onSecret(value, it) },
                example = R.string.store_submit_text_label_hint,
            )
        }
    }
}

/** The phone the author tried it on, which is published with the flow; all but the language can be left out. */
@Composable
internal fun TestedOnSection(state: StoreSubmitState, onShareDevice: (Boolean) -> Unit) {
    val tested = state.testedOn ?: return
    SettingsGroup(title = stringResource(R.string.store_submit_tested), footer = stringResource(R.string.store_submit_tested_hint)) {
        item { shapes ->
            SettingsItem(
                shapes = shapes,
                title = testedOnText(tested, currentLocale()),
                leading = { Icon(Icons.Outlined.PhoneAndroid, contentDescription = null) },
            )
        }
        if (state.device?.let { it.android != null || it.brand != null } == true) {
            item { shapes ->
                SettingsSwitchItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_submit_tested_device),
                    checked = state.shareDevice,
                    onCheckedChange = onShareDevice,
                )
            }
        }
    }
}
