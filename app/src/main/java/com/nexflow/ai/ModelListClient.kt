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

import android.util.Log
import com.nexflow.prefs.AiProvider
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One model a service offers, as far as every service agrees on what that means. */
data class ModelOption(
    val id: String,
    /** A friendlier name when the service gives one; [id] is what a request needs. */
    val name: String? = null,
    /** Unix seconds, when the service says; used to put the newest first. */
    val created: Long? = null,
)

/**
 * `GET {base}/models` of an OpenAI-style service (OpenAI, OpenRouter, Ollama and the like) or of
 * Anthropic, for the model picker. Gemini's own list stays with [GeminiClient], which also knows
 * its quirks.
 */
@Singleton
class ModelListClient @Inject constructor(
    private val httpClient: HttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    suspend fun list(provider: AiProvider, endpoint: CustomEndpoint): Result<List<ModelOption>> = runCatching {
        val anthropic = provider == AiProvider.ANTHROPIC
        val response = try {
            httpClient.get("${endpoint.baseUrl}/models") {
                endpoint.apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
                if (anthropic) {
                    header(AnthropicClient.VERSION_HEADER, AnthropicClient.API_VERSION)
                    // 20 by default; the longest list there is fits in one page of this size.
                    parameter("limit", ANTHROPIC_PAGE_SIZE)
                }
                // OpenRouter lists hundreds, many that cannot take tools at all; it filters for us.
                if (provider == AiProvider.OPENROUTER) parameter("supported_parameters", "tools")
            }
        } catch (e: Exception) {
            Log.e(TAG, "models transport failure", e)
            throw if (e is IOException) GeminiException.Network(e.message ?: "network error") else e
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            Log.e(TAG, "models HTTP ${response.status.value}: $body")
            val retryAfter = response.headers[HttpHeaders.RetryAfter]
            throw if (anthropic) {
                AnthropicErrors.mapHttpError(response.status.value, body, retryAfter)
            } else {
                OpenAiErrors.mapHttpError(response.status.value, body, retryAfter)
            }
        }
        ModelFilters.chatModels(provider, if (anthropic) parseAnthropic(body) else parse(body))
    }

    /** Anthropic's entries name the model `display_name` and date it with an RFC 3339 `created_at`. */
    internal fun parseAnthropic(body: String): List<ModelOption> =
        json.decodeFromString(AnthropicModelsBody.serializer(), body).data
            .filter { it.id.isNotBlank() }
            .map {
                ModelOption(
                    it.id,
                    it.displayName?.takeIf { name -> name.isNotBlank() && name != it.id },
                    it.createdAt?.let { at -> runCatching { java.time.Instant.parse(at).epochSecond }.getOrNull() },
                )
            }

    internal fun parse(body: String): List<ModelOption> =
        json.decodeFromString(ModelsBody.serializer(), body).data
            .filter { it.id.isNotBlank() }
            .map { ModelOption(it.id, it.name?.takeIf { name -> name.isNotBlank() && name != it.id }, it.created) }

    @Serializable
    private data class ModelsBody(val data: List<Entry> = emptyList())

    @Serializable
    private data class Entry(val id: String = "", val name: String? = null, val created: Long? = null)

    @Serializable
    private data class AnthropicModelsBody(val data: List<AnthropicEntry> = emptyList())

    @Serializable
    private data class AnthropicEntry(
        val id: String = "",
        @SerialName("display_name") val displayName: String? = null,
        @SerialName("created_at") val createdAt: String? = null,
    )

    private companion object {
        const val TAG = "ModelListClient"
        const val ANTHROPIC_PAGE_SIZE = 1000
    }
}

/**
 * Which of a service's models to offer for the assistant, and in what order.
 *
 * OpenAI's list says nothing about what a model is for (only id, created, owned_by), so the
 * unwanted kinds are weeded out by name. That is a guess, not OpenAI's own classification, and
 * a model it wrongly hides is still reachable: the picker always lets the user type a name.
 */
object ModelFilters {
    private val NOT_FOR_CHAT = listOf(
        "embedding", "tts", "whisper", "dall-e", "moderation", "audio", "realtime", "transcribe",
        "image", "sora", "davinci", "babbage", "computer-use",
        // Real-time voice models: a live list showed gpt-live-*.
        "-live",
    )

    fun chatModels(provider: AiProvider, models: List<ModelOption>): List<ModelOption> = when (provider) {
        AiProvider.OPENAI -> models
            .filter { model -> NOT_FOR_CHAT.none { it in model.id.lowercase() } }
            .sortedWith(compareByDescending<ModelOption> { it.created ?: 0L }.thenBy { it.id })

        // OpenRouter has already filtered to tool-capable chat models; its own order is by
        // popularity, which is the useful one. Anthropic lists only Claude models, newest first.
        AiProvider.OPENROUTER, AiProvider.ANTHROPIC -> models

        else -> models.sortedBy { it.id }
    }

    /** Case-insensitive match on the id or the friendly name; blank matches everything. */
    fun search(models: List<ModelOption>, query: String): List<ModelOption> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return models
        return models.filter { needle in it.id.lowercase() || needle in it.name.orEmpty().lowercase() }
    }
}
