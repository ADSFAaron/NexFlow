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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * How the Claude API reports failure: `{"type":"error","error":{"type","message"},"request_id"}`,
 * the same shape in an HTTP body and in a stream's `event: error`. Turned into the exception
 * types the other services' errors become, so the retry logic and the messages carry over.
 */
internal object AnthropicErrors {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * The 400 for a thinking block that no longer fits the conversation it was written in: the
     * system prompt, the tools or an earlier turn changed since (this app trims old turns, which
     * is such a change). Recoverable by asking for the block to be dropped; see [AnthropicClient].
     */
    private const val BINDING_HINT = "bound to a different conversation"

    fun isBindingMismatch(statusCode: Int, body: String): Boolean =
        statusCode == 400 && BINDING_HINT in (error(body)?.string("message") ?: body)

    fun mapHttpError(statusCode: Int, body: String, retryAfter: String?): GeminiException {
        val error = error(body)
        val message = error?.string("message") ?: "HTTP $statusCode"
        return when {
            // Anthropic reports an empty balance as a plain 400 ("Your credit balance is too
            // low ..."), and a spend limit set by the user the same way. Neither passes with time.
            statusCode == 400 && isOutOfCredit(message) -> GeminiException.RateLimited(message, noQuota = true)
            statusCode == 401 || statusCode == 403 -> GeminiException.InvalidKey(message)
            statusCode == 402 -> GeminiException.RateLimited(message, noQuota = true)
            statusCode == 404 -> GeminiException.ModelNotFound(message)
            // A monthly spend cap answers 429 without a retry-after and keeps doing so; a real
            // rate limit says when to come back.
            statusCode == 429 -> GeminiException.RateLimited(
                message = message,
                retryAfterMillis = retryAfter?.toDoubleOrNull()?.let { (it * 1000).toLong() },
                noQuota = retryAfter == null,
            )
            statusCode in UNAVAILABLE -> GeminiException.Unavailable(message)
            else -> GeminiException.Unknown(message)
        }
    }

    /** A failure inside a stream that was already answering 200. [type] is the error's own `type`. */
    fun mapStreamError(type: String?, message: String?): GeminiException {
        val text = message ?: type ?: "stream error"
        return when (type) {
            "overloaded_error", "api_error", "timeout_error" -> GeminiException.Unavailable(text)
            "rate_limit_error" -> GeminiException.RateLimited(text)
            "billing_error" -> GeminiException.RateLimited(text, noQuota = true)
            "authentication_error", "permission_error" -> GeminiException.InvalidKey(text)
            "not_found_error" -> GeminiException.ModelNotFound(text)
            else -> GeminiException.Unknown(text)
        }
    }

    private fun isOutOfCredit(message: String): Boolean {
        val lower = message.lowercase()
        return "credit balance" in lower || "spend limit" in lower
    }

    private fun error(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()?.get("error") as? JsonObject

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    /** 500 and 504 are the API's own, 502/503 a gateway's, 529 "overloaded". */
    private val UNAVAILABLE = setOf(500, 502, 503, 504, 529)
}
