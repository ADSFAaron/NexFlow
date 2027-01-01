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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.nexflow.ui.common.DiscardChangesDialog
import com.nexflow.R
import com.nexflow.core.automation.model.Action
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.data.toActionJson
import com.nexflow.data.toDomainAction
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val editorJson = Json { prettyPrint = true }
private const val MAX_SAVED_DRAFT_CHARS = 64 * 1024

private data class TypedActionDraft(
    val original: Action,
    val config: String,
    val policy: String,
    val completeBinding: Boolean = false,
)

private val typedDraftSaver = listSaver<TypedActionDraft, Any>(
    save = { draft ->
        val original = Json.encodeToString(ActionJson.serializer(), draft.original.toActionJson())
        // Large editor buffers still work in memory. Avoid putting them into Android saved state.
        if (original.length + draft.config.length + draft.policy.length <= MAX_SAVED_DRAFT_CHARS) {
            listOf(original, draft.config, draft.policy, draft.completeBinding)
        } else emptyList()
    },
    restore = { values ->
        TypedActionDraft(
            Json.decodeFromString(ActionJson.serializer(), values[0] as String).toDomainAction(),
            values[1] as String,
            values[2] as String,
            values[3] as Boolean,
        )
    },
)

@Composable
internal fun TypedActionDialog(
    action: Action,
    title: String,
    onSave: suspend (Action, String, String, Boolean) -> Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onRecordTarget: (() -> Unit)? = null,
) {
    var draft by rememberSaveable(action.id, stateSaver = typedDraftSaver) {
        mutableStateOf(TypedActionDraft(
            original = action,
            config = editorJson.encodeToString(JsonObject.serializer(), action.configJson),
            policy = action.policy?.let { editorJson.encodeToString(ActionPolicy.serializer(), it) }.orEmpty(),
        ))
    }
    var saving by remember { mutableStateOf(false) }
    var confirmDiscard by rememberSaveable(action.id) { mutableStateOf(false) }
    // What the two boxes hold for a step nobody has typed in yet.
    fun configText(of: Action) = editorJson.encodeToString(JsonObject.serializer(), of.configJson)
    fun policyText(of: Action) = of.policy?.let { editorJson.encodeToString(ActionPolicy.serializer(), it) }.orEmpty()
    var failure by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val defaultError = stringResource(R.string.fd_typed_save_failed)
    val jsonStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace)

    AlertDialog(
        onDismissRequest = {
            val changed = draft.completeBinding ||
                draft.config != configText(draft.original) || draft.policy != policyText(draft.original)
            if (saving) Unit else if (changed) confirmDiscard = true else onDismiss()
        },
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                // Recording first: for a step waiting on its target, it is the fix a user can do.
                if (onRecordTarget != null) RecordTargetButton(onRecordTarget, enabled = !saving)
                OutlinedTextField(
                    value = draft.config,
                    onValueChange = {
                        draft = draft.copy(config = it)
                        failure = null
                    },
                    label = { Text(stringResource(R.string.fd_typed_config)) },
                    textStyle = jsonStyle,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    maxLines = 8,
                )
                OutlinedTextField(
                    value = draft.policy,
                    onValueChange = {
                        draft = draft.copy(policy = it)
                        failure = null
                    },
                    label = { Text(stringResource(R.string.fd_typed_policy)) },
                    textStyle = jsonStyle,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !saving,
                    maxLines = 8,
                )
                if (draft.original.origin?.bindingStatus == BindingStatus.NEEDS_BINDING) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(
                            value = draft.completeBinding,
                            enabled = !saving,
                            role = Role.Checkbox,
                            onValueChange = {
                                draft = draft.copy(completeBinding = it)
                                failure = null
                            },
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Checkbox(checked = draft.completeBinding, enabled = !saving, onCheckedChange = null)
                        Text(stringResource(R.string.fd_typed_complete_binding))
                    }
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !saving && draft.config.isNotBlank(),
                onClick = {
                    saving = true
                    failure = null
                    scope.launch {
                        try {
                            val current = draft
                            if (onSave(current.original, current.config, current.policy, current.completeBinding)) {
                                onDismiss()
                            } else {
                                failure = defaultError
                            }
                        } catch (error: IllegalArgumentException) {
                            failure = error.message ?: defaultError
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDelete, enabled = !saving) {
                Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
            TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.action_cancel)) }
        },
    )

    if (confirmDiscard) DiscardChangesDialog(onKeep = { confirmDiscard = false }, onDiscard = onDismiss)
}
