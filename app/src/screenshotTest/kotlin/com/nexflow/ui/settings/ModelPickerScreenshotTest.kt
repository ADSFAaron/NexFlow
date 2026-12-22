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

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.android.tools.screenshot.PreviewTest
import com.nexflow.ai.ModelOption
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.settings.AiSettingsViewModel.ModelsState
import com.nexflow.ui.theme.NexFlowTheme

/**
 * The model sheet's content (the sheet is its own window, which screenshots cannot capture, so
 * what goes inside it is drawn on the sheet's colour). One box on top; under it the list; and
 * when the text is not a listed model, a first row that uses it as typed.
 */
@Composable
private fun SheetPreview(state: ModelsState, query: String = "", selected: String? = null) {
    NexFlowTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            ModelPickerContent(
                state = state,
                query = query,
                onQueryChange = {},
                selectedModel = selected,
                onPick = {},
                onRetry = {},
            )
        }
    }
}

private val models = listOf(
    ModelOption("gpt-6.3-astra"),
    ModelOption("gpt-6-luna"),
    ModelOption("gpt-6.2-sol"),
    ModelOption("claude-sonnet-5-5", name = "Claude Sonnet 5.5"),
)

@PreviewTest
@LocaleThemePreviews
@Composable
fun ModelPickerLoaded() = SheetPreview(ModelsState.Loaded(models), selected = "gpt-6-luna")

@PreviewTest
@LocaleThemePreviews
@Composable
fun ModelPickerTypedName() = SheetPreview(ModelsState.Loaded(models), query = "my-own-model")

@PreviewTest
@LocaleThemePreviews
@Composable
fun ModelPickerFiltered() = SheetPreview(ModelsState.Loaded(models), query = "gpt-6.")

@PreviewTest
@LocaleThemePreviews
@Composable
fun ModelPickerLoadFailed() = SheetPreview(ModelsState.Error("HTTP 401"), query = "gpt-6-luna")
