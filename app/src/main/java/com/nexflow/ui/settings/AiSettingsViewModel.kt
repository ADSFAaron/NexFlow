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

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.ai.AiServices
import com.nexflow.ai.CustomEndpoint
import com.nexflow.ai.GeminiClient
import com.nexflow.ai.ModelListClient
import com.nexflow.ai.ModelOption
import com.nexflow.prefs.AiPrefs
import com.nexflow.prefs.AiProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Backs the model picker in Settings: fetches the models available to the user's API key. */
@HiltViewModel
class AiSettingsViewModel @Inject constructor(
    private val geminiClient: GeminiClient,
    private val modelListClient: ModelListClient,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    sealed interface ModelsState {
        data object Idle : ModelsState
        data object Loading : ModelsState
        data class Loaded(val models: List<ModelOption>) : ModelsState
        data class Error(val message: String?) : ModelsState
    }

    /**
     * What is typed into the open setting's dialog, null while it is untouched. Held here so that
     * it survives turning the phone, and deliberately not in saved instance state: it may be a key.
     */
    var draft by mutableStateOf<String?>(null)

    private val _modelsState = MutableStateFlow<ModelsState>(ModelsState.Idle)
    val modelsState: StateFlow<ModelsState> = _modelsState.asStateFlow()

    /** The models [provider] offers to the key saved for it. */
    fun loadModels(provider: AiProvider) {
        if (_modelsState.value is ModelsState.Loading) return
        _modelsState.value = ModelsState.Loading
        viewModelScope.launch {
            _modelsState.value = fetch(provider).fold(
                onSuccess = { ModelsState.Loaded(it) },
                onFailure = { ModelsState.Error(it.message) },
            )
        }
    }

    private suspend fun fetch(provider: AiProvider): Result<List<ModelOption>> {
        if (provider == AiProvider.GEMINI) {
            val key = AiPrefs.getApiKey(context) ?: return Result.failure(IllegalStateException("no key"))
            return geminiClient.listModels(key).map { models ->
                GeminiClient.chatModels(models).map { ModelOption(it.modelId, it.displayName) }
            }
        }
        // The model is what is being chosen, so the address and key are all a listing needs.
        val baseUrl = AiServices.of(provider).baseUrl ?: AiPrefs.getCustomBaseUrl(context)
            ?: return Result.failure(IllegalStateException("no address"))
        val endpoint = CustomEndpoint(baseUrl, AiPrefs.getServiceKey(context, provider), model = "")
        return modelListClient.list(provider, endpoint)
    }

    /** Drop stale results, e.g. after the API key changes or the sheet closes. */
    fun resetModels() {
        _modelsState.value = ModelsState.Idle
    }
}
