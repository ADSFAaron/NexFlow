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
package com.nexflow.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.ai.ModelFilters
import com.nexflow.ui.common.NexSearchField
import com.nexflow.ui.common.inContainerColors

/**
 * What the model sheet shows: one search box, and under it the models the service says the key
 * can reach, filtered as you type.
 *
 * The box is also how a model is typed in by name. A list can fail to load, and any filtering of
 * it is a guess about what a model is for, so a name that is not in the list is always one to
 * use: when the text is not the id of a listed model, the first row is "Use “text”". That is one
 * box doing both jobs, where there used to be a second, identical-looking box under the list.
 * It stays on screen while the list loads and when it fails to.
 *
 * Stateless, so the sheet around it ([ModelPickerSheet]) owns the query and a preview or test can
 * hand it any state.
 */
@Composable
internal fun ModelPickerContent(
    state: AiSettingsViewModel.ModelsState,
    query: String,
    onQueryChange: (String) -> Unit,
    selectedModel: String?,
    onPick: (String) -> Unit,
    onRetry: () -> Unit,
) {
    val models = (state as? AiSettingsViewModel.ModelsState.Loaded)?.models.orEmpty()
    val shown = ModelFilters.search(models, query)
    val typed = query.trim()
    val offerTyped = typed.isNotEmpty() && models.none { it.id.equals(typed, ignoreCase = true) }

    Column(modifier = Modifier.imePadding()) {
        NexSearchField(
            query = query,
            onQueryChange = onQueryChange,
            placeholder = stringResource(R.string.settings_ai_model_search),
            // A model id is an identifier; the keyboard "correcting" it is a bug.
            autoCorrect = false,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
        when (state) {
            AiSettingsViewModel.ModelsState.Idle,
            AiSettingsViewModel.ModelsState.Loading,
            -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 24.dp),
                horizontalArrangement = Arrangement.Center,
            ) { CircularProgressIndicator() }

            is AiSettingsViewModel.ModelsState.Error -> Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_ai_model_load_failed) +
                        (state.message?.let { "\n$it" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                Spacer(Modifier.height(12.dp))
                OutlinedButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            }

            is AiSettingsViewModel.ModelsState.Loaded -> Unit
        }
        if (state !is AiSettingsViewModel.ModelsState.Idle && state !is AiSettingsViewModel.ModelsState.Loading) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 360.dp)
                    .selectableGroup(),
            ) {
                if (offerTyped) {
                    item(key = "typed") {
                        ListItem(
                            headlineContent = { Text(stringResource(R.string.settings_ai_model_use_typed, typed)) },
                            leadingContent = { Icon(Icons.Outlined.Add, contentDescription = null) },
                            colors = ListItemDefaults.inContainerColors(),
                            modifier = Modifier.clickable { onPick(typed) },
                        )
                    }
                }
                items(shown.size, key = { shown[it].id }) { index ->
                    val model = shown[index]
                    ListItem(
                        headlineContent = { Text(model.name ?: model.id) },
                        supportingContent = if (model.name != null) {
                            { Text(model.id) }
                        } else {
                            null
                        },
                        leadingContent = { RadioButton(selected = selectedModel == model.id, onClick = null) },
                        colors = ListItemDefaults.inContainerColors(),
                        modifier = Modifier.selectable(
                            selected = selectedModel == model.id,
                            role = Role.RadioButton,
                            onClick = { onPick(model.id) },
                        ),
                    )
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}
