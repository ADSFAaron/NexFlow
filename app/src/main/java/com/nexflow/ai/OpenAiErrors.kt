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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * How OpenAI-style services report failure, shared by Chat Completions and Responses (and the
 * services that copy either): `{"error": {"message", "type", "code"}}`, or a bare string from
 * some local servers. Turned into the same exception types Gemini's errors become, so the retry
 * logic and the messages carry over.
 */
internal object OpenAiErrors {
    private val json = Json { ignoreUnknownKeys = true }

    fun mapHttpError(statusCode: Int, body: String, retryAfter: String?): GeminiException {
        val error = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()?.get("error")
        val message = error?.let(::errorMessage) ?: "HTTP $statusCode"
        val code = ((error as? JsonObject)?.get("code") as? JsonPrimitive)?.contentOrNull
        return when {
            // The newer reasoning models refuse tools on Chat Completions and say where to go.
            // Waiting or retrying cannot fix it, and "HTTP 400: ..." in English tells a user
            // nothing about what to change.
            statusCode == 400 && RESPONSES_HINT in message -> GeminiException.NeedsResponsesApi(message)
            statusCode == 401 || statusCode == 403 -> GeminiException.InvalidKey(message)
            statusCode == 404 -> GeminiException.ModelNotFound(message)
            statusCode == 429 -> GeminiException.RateLimited(
                message = message,
                retryAfterMillis = retryAfter?.toDoubleOrNull()?.let { (it * 1000).toLong() },
                // OpenAI's out-of-credit answer. Waiting can't fix it, unlike a real rate limit.
                noQuota = code == "insufficient_quota",
            )
            statusCode == 500 || statusCode == 502 || statusCode == 503 -> GeminiException.Unavailable(message)
            else -> GeminiException.Unknown(message)
        }
    }

    /**
     * A failure reported inside a stream that was already answering 200. [code] is the error's
     * `code` (Responses: `rate_limit_exceeded`, `server_error`, `insufficient_quota`, ...).
     */
    fun mapStreamError(code: String?, message: String?): GeminiException {
        val text = message ?: code ?: "stream error"
        return when (code) {
            "rate_limit_exceeded" -> GeminiException.RateLimited(text)
            "insufficient_quota" -> GeminiException.RateLimited(text, noQuota = true)
            "server_error" -> GeminiException.Unavailable(text)
            "invalid_api_key" -> GeminiException.InvalidKey(text)
            "model_not_found" -> GeminiException.ModelNotFound(text)
            else -> GeminiException.Unknown(text)
        }
    }

    /** OpenAI nests the message in an object; Ollama's own errors are a bare string. */
    fun errorMessage(error: JsonElement): String? = when (error) {
        is JsonObject -> (error["message"] as? JsonPrimitive)?.contentOrNull
        is JsonPrimitive -> error.contentOrNull
        else -> null
    }

    /** What OpenAI's message says when a model needs the Responses endpoint. */
    private const val RESPONSES_HINT = "/v1/responses"
}
