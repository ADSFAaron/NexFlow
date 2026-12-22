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
package com.nexflow.ai

import com.nexflow.prefs.AiProvider

/** Which wire protocol a service speaks. */
enum class AiProtocol {
    /** Google's own `generateContent`. */
    GEMINI,

    /** OpenAI's Responses API: what OpenAI's newer models need for function tools. */
    OPENAI_RESPONSES,

    /** Anthropic's own Messages API, for the Claude models. */
    ANTHROPIC,

    /** The Chat Completions shape that OpenRouter, Ollama and most others copy. */
    CHAT_COMPLETIONS,
}

/**
 * What is fixed about a service the user can choose, as opposed to what they enter (a key, a
 * model). [baseUrl] is null for the one service whose address the user types.
 */
data class AiServiceSpec(
    val provider: AiProvider,
    val protocol: AiProtocol,
    val baseUrl: String?,
    /** Where to create a key, or null when the service has no single page for it. */
    val keyUrl: String?,
    /** Whether a model list can be fetched for this service once it is reachable. */
    val listsModels: Boolean,
) {
    /** The domain messages go to, for telling the user. Null for a service with no fixed address. */
    val host: String? get() = baseUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() }

    /** The domain of the page where a key is created, shown under the link so it is clear where it goes. */
    val keyHost: String? get() = keyUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() }
}

object AiServices {
    private val specs = listOf(
        AiServiceSpec(AiProvider.GEMINI, AiProtocol.GEMINI, null, "https://aistudio.google.com/apikey", listsModels = true),
        AiServiceSpec(
            AiProvider.OPENAI,
            AiProtocol.OPENAI_RESPONSES,
            "https://api.openai.com/v1",
            "https://platform.openai.com/api-keys",
            listsModels = true,
        ),
        AiServiceSpec(
            AiProvider.ANTHROPIC,
            AiProtocol.ANTHROPIC,
            "https://api.anthropic.com/v1",
            "https://platform.claude.com/keys/api-keys",
            listsModels = true,
        ),
        AiServiceSpec(
            AiProvider.OPENROUTER,
            AiProtocol.CHAT_COMPLETIONS,
            "https://openrouter.ai/api/v1",
            "https://openrouter.ai/keys",
            listsModels = true,
        ),
        AiServiceSpec(AiProvider.CUSTOM, AiProtocol.CHAT_COMPLETIONS, null, null, listsModels = true),
    )

    fun of(provider: AiProvider): AiServiceSpec = specs.first { it.provider == provider }
}
