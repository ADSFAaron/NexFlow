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
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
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
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Talks to OpenAI's Responses API (`POST /v1/responses`).
 *
 * Why this exists next to [OpenAiCompatibleClient]: OpenAI's newer reasoning models refuse
 * function tools on Chat Completions ("Function tools with reasoning_effort are not supported
 * ... use /v1/responses"), and the assistant is nothing without function tools. Services that
 * only copy Chat Completions (OpenRouter, Ollama, ...) stay on that client.
 *
 * Like the other clients it translates at the edge: the rest of the assistant keeps its
 * Gemini-shaped history, requests go out through [OpenAiResponsesMapper] and the stream comes
 * back as [GenerateContentResponse] through [OpenAiResponsesAssembler].
 *
 * Responses are **not stored** (`store: false`): a stored response stays on OpenAI's side for at
 * least 30 days by default, and what is sent here includes the settings of the user's flows.
 */
@Singleton
class OpenAiResponsesClient @Inject constructor(
    private val httpClient: HttpClient,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }

    fun streamGenerateContent(
        endpoint: CustomEndpoint,
        request: GenerateContentRequest,
    ): Flow<GenerateContentResponse> = flow {
        val requestBody = OpenAiResponsesMapper.toRequestBody(endpoint.model, request).toString()
        Log.d(TAG, "responses → model=${endpoint.model}, ${request.contents.size} contents")
        val statement = httpClient.preparePost("${endpoint.baseUrl}/responses") {
            endpoint.apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            contentType(ContentType.Application.Json)
            setBody(requestBody)
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                // A reasoning model can think for minutes before its first byte of text.
                socketTimeoutMillis = 300_000
            }
        }
        try {
            statement.execute { response ->
                if (response.status.value !in 200..299) {
                    val body = response.bodyAsText()
                    Log.e(TAG, "responses HTTP ${response.status.value} (model=${endpoint.model}): $body")
                    throw OpenAiErrors.mapHttpError(response.status.value, body, response.headers[HttpHeaders.RetryAfter])
                }
                val assembler = OpenAiResponsesAssembler(endpoint.model)
                val channel = response.bodyAsChannel()
                while (true) {
                    val line = channel.readUTF8Line() ?: break
                    val event = parseSseLine(line) ?: continue
                    assembler.accept(event)?.let { emit(it) }
                }
                // A stream that just stops is a dropped connection, not a finished answer.
                if (!assembler.finished) throw GeminiException.Network("stream ended early")
            }
        } catch (e: Exception) {
            if (e is GeminiException || e is CancellationException) throw e
            Log.e(TAG, "responses transport failure (model=${endpoint.model})", e)
            // Ktor's timeout exceptions are IOExceptions too.
            throw if (e is IOException) GeminiException.Network(e.message ?: "network error") else e
        }
    }

    /**
     * One SSE line → one event, or null for anything else. The event's name is repeated inside
     * its data as `type`, so the `event:` lines are not needed.
     */
    internal fun parseSseLine(line: String): JsonObject? {
        if (!line.startsWith("data:")) return null
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty() || payload == "[DONE]") return null
        return runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrElse {
            Log.w(TAG, "unparseable SSE payload skipped: ${payload.take(120)}")
            null
        }
    }

    private companion object {
        const val TAG = "OpenAiResponsesClient"
    }
}

/** [GenerateContentRequest] → a Responses API request body. */
internal object OpenAiResponsesMapper {

    fun toRequestBody(model: String, request: GenerateContentRequest): JsonObject = buildJsonObject {
        put("model", model)
        put("stream", true)
        // Never stored on OpenAI's side. Reasoning items then come back with their own
        // encrypted_content, which is what lets them be replayed below.
        put("store", false)
        request.systemInstruction?.let { system ->
            put("instructions", system.parts.mapNotNull { it.text }.joinToString("\n"))
        }
        put("input", JsonArray(input(model, request)))
        val declarations = request.tools.orEmpty().flatMap { it.functionDeclarations }
        if (declarations.isNotEmpty()) {
            putJsonArray("tools") { declarations.forEach { add(tool(it)) } }
        }
    }

    /** Flat, unlike Chat Completions' `{type, function: {...}}`. */
    private fun tool(declaration: GeminiFunctionDeclaration) = buildJsonObject {
        put("type", "function")
        put("name", declaration.name)
        put("description", declaration.description)
        declaration.parameters?.let { put("parameters", it) }
        // The schemas are written for Gemini and were never made to satisfy strict mode, where
        // every property must be required; left unsaid, the API would try strict first.
        put("strict", false)
    }

    private fun input(model: String, request: GenerateContentRequest): List<JsonObject> = buildList {
        // The history carries no call ids, so they are derived from position: all that matters is
        // that an output names the call just before it. Trimming never separates the two.
        var callIds = emptyList<String>()
        request.contents.forEachIndexed { index, content ->
            val responses = content.parts.mapNotNull { it.functionResponse }
            when {
                responses.isNotEmpty() -> responses.forEachIndexed { i, response ->
                    add(
                        buildJsonObject {
                            put("type", "function_call_output")
                            put("call_id", callIds.getOrElse(i) { callId(index, i) })
                            put("output", response.response.toString())
                        },
                    )
                }

                content.role == "model" -> callIds = addModelTurn(model, index, content)

                else -> add(userMessage(content))
            }
        }
    }

    /** Everything the model said in one turn, in the order it said it. Returns the call ids used. */
    private fun MutableList<JsonObject>.addModelTurn(model: String, index: Int, content: GeminiContent): List<String> {
        val ids = mutableListOf<String>()
        val text = StringBuilder()
        fun flushText() {
            val said = text.toString().trim()
            if (said.isNotEmpty()) add(assistantMessage(said))
            text.clear()
        }
        content.parts.forEach { part ->
            val reasoning = part.providerItem
            when {
                // Only the model that wrote a reasoning item can read it back.
                reasoning != null -> if (reasoning.model == model) {
                    flushText()
                    add(reasoning.item)
                }
                part.functionCall != null -> {
                    flushText()
                    val id = callId(index, ids.size)
                    ids += id
                    add(
                        buildJsonObject {
                            put("type", "function_call")
                            put("call_id", id)
                            put("name", part.functionCall.name)
                            put("arguments", part.functionCall.args.toString())
                        },
                    )
                }
                part.thought != true && part.text != null -> {
                    if (text.isNotEmpty()) text.append('\n')
                    text.append(part.text)
                }
            }
        }
        flushText()
        return ids
    }

    private fun callId(contentIndex: Int, callIndex: Int) = "call_${contentIndex}_$callIndex"

    private fun assistantMessage(text: String) = buildJsonObject {
        put("role", "assistant")
        put("content", text)
    }

    private fun userMessage(content: GeminiContent): JsonObject {
        val images = content.parts.mapNotNull { it.inlineData }
        val text = content.parts.mapNotNull { it.text }.joinToString("\n")
        if (images.isEmpty()) {
            return buildJsonObject {
                put("role", "user")
                put("content", text)
            }
        }
        return buildJsonObject {
            put("role", "user")
            put(
                "content",
                buildJsonArray {
                    if (text.isNotBlank()) {
                        addJsonObject {
                            put("type", "input_text")
                            put("text", text)
                        }
                    }
                    images.forEach { image ->
                        addJsonObject {
                            put("type", "input_image")
                            put("image_url", "data:${image.mimeType};base64,${image.data}")
                        }
                    }
                },
            )
        }
    }
}

/**
 * Streamed Responses events → the chunks [AiChatOrchestrator] folds together.
 *
 * Text goes straight through so it can be shown as it arrives. Everything else is taken from
 * `response.output_item.done`, which carries the finished item whole: a function call's
 * arguments arrive complete there instead of as fragments to stitch, and a reasoning item
 * arrives with the encrypted content that has to be sent back. Usage comes with
 * `response.completed`.
 */
internal class OpenAiResponsesAssembler(private val model: String) {

    /** True once the stream said how it ended. Without that it was cut off. */
    var finished = false
        private set

    /** @throws GeminiException when the stream reports a failure. */
    fun accept(event: JsonObject): GenerateContentResponse? {
        return when (event.string("type")) {
            "response.output_text.delta", "response.refusal.delta" ->
                event.string("delta")?.takeIf { it.isNotEmpty() }?.let { chunk(GeminiPart(text = it)) }

            "response.output_item.done" -> (event["item"] as? JsonObject)?.let(::item)

            "response.completed", "response.incomplete" -> {
                finished = true
                val response = event["response"] as? JsonObject
                response?.get("usage")?.let { it as? JsonObject }?.toGeminiUsage()
                    ?.let { GenerateContentResponse(usageMetadata = it) }
            }

            "response.failed" -> {
                val error = (event["response"] as? JsonObject)?.get("error") as? JsonObject
                throw OpenAiErrors.mapStreamError(error?.string("code"), error?.string("message"))
            }

            "error" -> throw OpenAiErrors.mapStreamError(event.string("code"), event.string("message"))

            else -> null
        }
    }

    private fun item(item: JsonObject): GenerateContentResponse? = when (item.string("type")) {
        "function_call" -> chunk(
            GeminiPart(
                // Malformed arguments go through as empty, so validation reports what's missing
                // and the model gets a chance to repair it, instead of the whole turn failing.
                functionCall = GeminiFunctionCall(
                    item.string("name").orEmpty(),
                    runCatching { Json.parseToJsonElement(item.string("arguments").orEmpty()) as? JsonObject }
                        .getOrNull() ?: JsonObject(emptyMap()),
                ),
                // The conversation may later move to Gemini 3, which rejects any function call
                // without a signature. This is Google's documented value for calls it didn't issue.
                thoughtSignature = FOREIGN_CALL_SIGNATURE,
            ),
        )

        // Without its encrypted content a reasoning item cannot be replayed from a stateless
        // request (its id points at something OpenAI never kept), so there is nothing to keep.
        "reasoning" -> item.string("encrypted_content")?.takeIf { it.isNotEmpty() }?.let {
            chunk(GeminiPart(thought = true, providerItem = ProviderItem(model, item)))
        }

        else -> null
    }

    private fun chunk(part: GeminiPart) = GenerateContentResponse(
        candidates = listOf(GeminiCandidate(content = GeminiContent(role = "model", parts = listOf(part)))),
    )

    private fun JsonObject.toGeminiUsage(): GeminiUsageMetadata {
        val input = int("input_tokens")
        val output = int("output_tokens")
        // Unlike Gemini, reasoning is counted inside output_tokens here.
        val reasoning = (this["output_tokens_details"] as? JsonObject)?.int("reasoning_tokens") ?: 0
        val cached = (this["input_tokens_details"] as? JsonObject)?.int("cached_tokens") ?: 0
        return GeminiUsageMetadata(
            promptTokenCount = input,
            cachedContentTokenCount = cached,
            candidatesTokenCount = output - reasoning,
            thoughtsTokenCount = reasoning,
            totalTokenCount = int("total_tokens").takeIf { it > 0 } ?: (input + output),
        )
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int = (this[key] as? JsonPrimitive)?.intOrNull ?: 0

    private companion object {
        const val FOREIGN_CALL_SIGNATURE = "skip_thought_signature_validator"
    }
}
