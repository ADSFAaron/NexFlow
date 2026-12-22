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
import com.nexflow.BuildConfig
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.utils.io.readUTF8Line
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

sealed class GeminiException(message: String) : Exception(message) {
    class InvalidKey(message: String) : GeminiException(message)
    /**
     * 429. Three different situations share the status code, and only the first is worth
     * waiting out — the body's `QuotaFailure` says which one it is:
     * - a per-minute limit: [retryAfterMillis] (from `RetryInfo`) says when it frees up;
     * - a per-day limit ([daily]): resets at midnight Pacific time, not within a conversation;
     * - a quota of zero ([noQuota]): the key's tier does not include this model at all.
     */
    class RateLimited(
        message: String,
        val retryAfterMillis: Long? = null,
        val daily: Boolean = false,
        val noQuota: Boolean = false,
    ) : GeminiException(message)

    /**
     * The server side could not take the request right now — 503 "This model is currently
     * experiencing high demand", or a 500/502. Google's error reference says to wait and retry
     * with exponential backoff; it has nothing to do with the request, so the same request is
     * worth sending again (see [AiChatOrchestrator]).
     */
    class Unavailable(message: String) : GeminiException(message)
    class ModelNotFound(message: String) : GeminiException(message)

    /**
     * An OpenAI model that Chat Completions cannot serve with tools (the newer reasoning models).
     * The fix is the OpenAI service, which speaks the Responses API, not another attempt.
     */
    class NeedsResponsesApi(message: String) : GeminiException(message)

    /**
     * The model declined to answer (Claude's `stop_reason: "refusal"`). Not an outage and not
     * worth a retry: the request itself was turned down, so the user is told to rephrase it.
     */
    class Refused(message: String) : GeminiException(message)
    class Network(message: String) : GeminiException(message)
    class Unknown(message: String) : GeminiException(message)
}

@Singleton
class GeminiClient @Inject constructor(
    private val httpClient: HttpClient,
) {
    // The shared client's ContentNegotiation uses strict default Json; Gemini responses carry
    // fields we don't model (usageMetadata, safetyRatings, ...), so (de)serialization happens
    // here with a lenient instance and plain-string bodies.
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = false
        explicitNulls = false
    }

    suspend fun generateContent(
        apiKey: String,
        model: String,
        request: GenerateContentRequest,
    ): Result<GenerateContentResponse> = runCatching {
        val requestBody = json.encodeToString(GenerateContentRequest.serializer(), request.withoutProviderItems())
        Log.d(TAG, "generateContent → model=$model, ${request.contents.size} contents, ${requestBody.length} chars")
        logLongDebug("generateContent request", requestBody)
        val response = try {
            httpClient.post("$BASE_URL/models/$model:generateContent") {
                header(API_KEY_HEADER, apiKey)
                contentType(ContentType.Application.Json)
                setBody(requestBody)
                // LLM turns routinely exceed the shared client's 30 s budget.
                timeout {
                    requestTimeoutMillis = 90_000
                    socketTimeoutMillis = 90_000
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "generateContent transport failure (model=$model)", e)
            throw e.asNetworkOrRethrow()
        }
        val body = response.bodyAsText()
        if (response.status.value !in 200..299) {
            Log.e(TAG, "generateContent HTTP ${response.status.value} (model=$model): $body")
            throw response.toGeminiException(body)
        }
        logLongDebug("generateContent response", body)
        json.decodeFromString(GenerateContentResponse.serializer(), body)
    }

    /**
     * Same turn as [generateContent], but the response arrives in pieces so the UI can show the
     * answer forming instead of a spinner that sits there for half a minute.
     *
     * Server-sent events, per the API docs: `:streamGenerateContent?alt=sse`, one
     * `GenerateContentResponse` per `data:` line. Parsed by hand rather than with
     * `ktor-client-sse` — the format is three lines of code and this avoids a dependency whose
     * POST-with-body support we'd have to verify anyway.
     *
     * Failures are thrown, not wrapped in [Result]: a stream can fail after the first chunk, so
     * the caller has to handle mid-flight errors regardless.
     */
    fun streamGenerateContent(
        apiKey: String,
        model: String,
        request: GenerateContentRequest,
    ): Flow<GenerateContentResponse> = flow {
        val requestBody = json.encodeToString(GenerateContentRequest.serializer(), request.withoutProviderItems())
        Log.d(TAG, "streamGenerateContent → model=$model, ${request.contents.size} contents")
        logLongDebug("streamGenerateContent request", requestBody)
        val statement = httpClient.preparePost("$BASE_URL/models/$model:streamGenerateContent") {
            parameter("alt", "sse")
            header(API_KEY_HEADER, apiKey)
            contentType(ContentType.Application.Json)
            setBody(requestBody)
            timeout {
                // A long answer can legitimately stream for minutes, so the overall request
                // budget goes away and the socket timeout — time between bytes — takes over.
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                socketTimeoutMillis = 90_000
            }
        }
        try {
            statement.execute { response ->
                if (response.status.value !in 200..299) {
                    val body = response.bodyAsText()
                    Log.e(TAG, "streamGenerateContent HTTP ${response.status.value} (model=$model): $body")
                    throw mapHttpError(response.status.value, body)
                }
                val channel = response.bodyAsChannel()
                while (true) {
                    val line = channel.readUTF8Line() ?: break
                    parseSseLine(line)?.let { emit(it) }
                }
            }
        } catch (e: Exception) {
            if (e is GeminiException || e is CancellationException) throw e
            Log.e(TAG, "streamGenerateContent transport failure (model=$model)", e)
            throw e.asNetworkOrRethrow()
        }
    }

    suspend fun listModels(apiKey: String): Result<List<GeminiModelInfo>> = runCatching {
        val models = mutableListOf<GeminiModelInfo>()
        var pageToken: String? = null
        do {
            val response = try {
                httpClient.get("$BASE_URL/models") {
                    header(API_KEY_HEADER, apiKey)
                    parameter("pageSize", 100)
                    pageToken?.let { parameter("pageToken", it) }
                }
            } catch (e: Exception) {
                Log.e(TAG, "listModels transport failure", e)
                throw e.asNetworkOrRethrow()
            }
            val body = response.bodyAsText()
            if (response.status.value !in 200..299) {
                Log.e(TAG, "listModels HTTP ${response.status.value}: $body")
                throw response.toGeminiException(body)
            }
            val page = json.decodeFromString(ListModelsResponse.serializer(), body)
            models += page.models
            pageToken = page.nextPageToken?.takeIf { it.isNotBlank() }
        } while (pageToken != null)
        models
    }

    /**
     * One line of the SSE body → one chunk, or null for everything that isn't a chunk: the blank
     * lines that separate events, comment/keep-alive lines, and the non-JSON terminator some
     * proxies append. A line we can't read is skipped rather than allowed to kill a turn that
     * has already streamed half an answer.
     */
    internal fun parseSseLine(line: String): GenerateContentResponse? {
        if (!line.startsWith(SSE_DATA_PREFIX)) return null
        val payload = line.removePrefix(SSE_DATA_PREFIX).trim()
        if (payload.isEmpty()) return null
        return runCatching {
            json.decodeFromString(GenerateContentResponse.serializer(), payload)
        }.getOrElse {
            Log.w(TAG, "unparseable SSE payload skipped: ${payload.take(120)}")
            null
        }
    }

    private fun HttpResponse.toGeminiException(body: String): GeminiException =
        mapHttpError(status.value, body)

    // A 400 is any malformed request (bad tool schema, model without function-calling support,
    // ...), NOT necessarily a bad key — only treat it as InvalidKey when the error body says so,
    // and surface the API's own message otherwise so the real cause reaches the user.
    internal fun mapHttpError(statusCode: Int, body: String): GeminiException {
        val error = runCatching {
            json.decodeFromString(GeminiErrorBody.serializer(), body).error
        }.getOrNull()
        val message = error?.message ?: "HTTP $statusCode"
        val reasons = error?.details.orEmpty().mapNotNull {
            (it["reason"] as? JsonPrimitive)?.contentOrNull
        }
        return when {
            statusCode == 401 || statusCode == 403 -> GeminiException.InvalidKey(message)
            statusCode == 400 &&
                ("API_KEY_INVALID" in reasons || message.contains("api key", ignoreCase = true)) ->
                GeminiException.InvalidKey(message)
            statusCode == 404 -> GeminiException.ModelNotFound(message)
            statusCode == 429 -> rateLimited(message, error?.details.orEmpty())
            // Not 504: that is the request running past its deadline, and sending the same
            // request again runs past it again.
            statusCode in RETRYABLE_SERVER_CODES -> GeminiException.Unavailable(message)
            else -> GeminiException.Unknown(message)
        }
    }

    /**
     * Reads the google.rpc details of a 429. `QuotaFailure.violations[].quotaId` names the
     * limit that ran out (e.g. `GenerateRequestsPerMinutePerProjectPerModel-FreeTier` vs
     * `...PerDayPerProjectPerModel-FreeTier`), `quotaValue` its size, and `RetryInfo.retryDelay`
     * (a protobuf Duration such as "37s" or "4.2s") how long to wait. `RetryInfo` alone cannot
     * be trusted: daily limits have been seen to carry a delay of seconds too.
     */
    private fun rateLimited(message: String, details: List<JsonObject>): GeminiException.RateLimited {
        fun JsonObject.type() = (this["@type"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val violations = details
            .filter { it.type().endsWith("QuotaFailure") }
            .flatMap { (it["violations"] as? JsonArray).orEmpty() }
            .filterIsInstance<JsonObject>()
        val quotaIds = violations.mapNotNull { (it["quotaId"] as? JsonPrimitive)?.contentOrNull }
        val retryDelay = details
            .firstOrNull { it.type().endsWith("RetryInfo") }
            ?.let { (it["retryDelay"] as? JsonPrimitive)?.contentOrNull }
        return GeminiException.RateLimited(
            message = message,
            retryAfterMillis = retryDelay?.removeSuffix("s")?.toDoubleOrNull()?.let { (it * 1000).toLong() },
            daily = quotaIds.any { it.contains("PerDay", ignoreCase = true) || it.contains("Daily", ignoreCase = true) },
            noQuota = violations.any { (it["quotaValue"] as? JsonPrimitive)?.contentOrNull == "0" },
        )
    }

    private fun Exception.asNetworkOrRethrow(): Exception = when (this) {
        is IOException, is HttpRequestTimeoutException ->
            GeminiException.Network(message ?: "network error")
        else -> this
    }

    // Full request/response bodies only in debug builds (they contain user prompts), chunked
    // because logcat truncates single entries around 4 KB. The API key is never logged.
    private fun logLongDebug(label: String, text: String) {
        if (!BuildConfig.DEBUG) return
        text.chunked(3000).forEachIndexed { i, chunk ->
            Log.d(TAG, "$label [$i]: $chunk")
        }
    }

    companion object {
        private const val TAG = "GeminiClient"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
        private const val API_KEY_HEADER = "x-goog-api-key"
        private const val SSE_DATA_PREFIX = "data: "
        private val RETRYABLE_SERVER_CODES = setOf(500, 502, 503)

        // Special-purpose variants that also report generateContent but can't drive the chat
        // (image generation, TTS, native audio, Live API, embeddings).
        private val NON_CHAT_KEYWORDS = listOf("image", "tts", "audio", "live", "embedding", "vision")

        // Families the pricing page lists as shut down (1.x and 2.0 as of June 2026) but that
        // models.list may still return.
        private val RETIRED_PREFIXES = listOf("gemini-1.", "gemini-2.0")

        /**
         * Models the picker should offer: text-chat Gemini models that support generateContent,
         * excluding retired families and anything self-described as deprecated, newest first.
         */
        fun chatModels(models: List<GeminiModelInfo>): List<GeminiModelInfo> =
            models.filter { model ->
                val id = model.modelId.lowercase()
                "generateContent" in model.supportedGenerationMethods &&
                    id.startsWith("gemini-") &&
                    NON_CHAT_KEYWORDS.none { it in id } &&
                    RETIRED_PREFIXES.none { id.startsWith(it) } &&
                    "deprecated" !in model.description.orEmpty().lowercase() &&
                    "deprecated" !in model.displayName.orEmpty().lowercase()
            }.sortedByDescending { it.modelId }
    }
}
