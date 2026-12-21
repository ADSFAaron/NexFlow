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
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Talks to Anthropic's Messages API (`POST /v1/messages`) for the Claude models.
 *
 * Like the other clients it translates at the edge: the rest of the assistant keeps its
 * Gemini-shaped history, requests go out through [AnthropicMapper] and the stream comes back
 * as [GenerateContentResponse] through [AnthropicAssembler].
 *
 * The key travels as `Authorization: Bearer`, which Anthropic's docs now give as the way to send
 * a Developer API key (`x-api-key` is called legacy there), and the API version is pinned.
 */
@Singleton
class AnthropicClient @Inject constructor(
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
        // A thinking block that no longer fits the conversation (an old turn was trimmed, say)
        // is answered with a 400 before anything streams. Anthropic's own remedy is to send the
        // same request again asking for such blocks to be dropped, which costs the model that
        // one piece of reasoning and nothing else.
        if (send(endpoint, request, dropMismatchedThinking = false)) {
            Log.w(TAG, "thinking block no longer matches the conversation; retrying with it dropped")
            send(endpoint, request, dropMismatchedThinking = true)
        }
    }

    /** @return true when the request must be sent again with mismatched thinking dropped. */
    private suspend fun FlowCollector<GenerateContentResponse>.send(
        endpoint: CustomEndpoint,
        request: GenerateContentRequest,
        dropMismatchedThinking: Boolean,
    ): Boolean {
        val requestBody = AnthropicMapper.toRequestBody(endpoint.model, request, dropMismatchedThinking).toString()
        Log.d(TAG, "messages → model=${endpoint.model}, ${request.contents.size} contents")
        val statement = httpClient.preparePost("${endpoint.baseUrl}/messages") {
            endpoint.apiKey?.let { header(HttpHeaders.Authorization, "Bearer $it") }
            header(VERSION_HEADER, API_VERSION)
            if (dropMismatchedThinking) header(BETA_HEADER, THINKING_BINDING_BETA)
            contentType(ContentType.Application.Json)
            setBody(requestBody)
            timeout {
                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                // Thinking can go on for a while before the first byte of text. The stream
                // sends pings meanwhile, but a proxy may swallow them.
                socketTimeoutMillis = 300_000
            }
        }
        var again = false
        try {
            statement.execute { response ->
                if (response.status.value !in 200..299) {
                    val body = response.bodyAsText()
                    if (!dropMismatchedThinking && AnthropicErrors.isBindingMismatch(response.status.value, body)) {
                        again = true
                        return@execute
                    }
                    Log.e(TAG, "messages HTTP ${response.status.value} (model=${endpoint.model}): $body")
                    throw AnthropicErrors.mapHttpError(response.status.value, body, response.headers[HttpHeaders.RetryAfter])
                }
                val assembler = AnthropicAssembler(endpoint.model)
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
            Log.e(TAG, "messages transport failure (model=${endpoint.model})", e)
            // Ktor's timeout exceptions are IOExceptions too.
            throw if (e is IOException) GeminiException.Network(e.message ?: "network error") else e
        }
        return again
    }

    /**
     * One SSE line → one event, or null for anything else. The event's name is repeated inside
     * its data as `type`, so the `event:` lines are not needed.
     */
    internal fun parseSseLine(line: String): JsonObject? {
        if (!line.startsWith("data:")) return null
        val payload = line.removePrefix("data:").trim()
        if (payload.isEmpty()) return null
        return runCatching { json.parseToJsonElement(payload) as? JsonObject }.getOrElse {
            Log.w(TAG, "unparseable SSE payload skipped: ${payload.take(120)}")
            null
        }
    }

    internal companion object {
        private const val TAG = "AnthropicClient"
        const val VERSION_HEADER = "anthropic-version"
        const val BETA_HEADER = "anthropic-beta"

        /** The current API version. Newer than `2023-06-01`, which still works but predates the Claude 5 models. */
        const val API_VERSION = "2026-10-21"

        /** What lets a request say what to do with a thinking block that no longer fits (`block_binding`). */
        const val THINKING_BINDING_BETA = "thinking-binding-controls-2026-08-01"
    }
}

/** [GenerateContentRequest] → a Messages API request body. */
internal object AnthropicMapper {

    /**
     * Required by the API. Thinking counts toward it, and so does a whole flow written into a
     * tool call; this is under every current model's limit, with room for both.
     */
    const val MAX_TOKENS = 16_000

    private val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }

    fun toRequestBody(
        model: String,
        request: GenerateContentRequest,
        dropMismatchedThinking: Boolean = false,
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("max_tokens", MAX_TOKENS)
        put("stream", true)
        request.systemInstruction?.let { system ->
            val text = system.parts.mapNotNull { it.text }.joinToString("\n")
            if (text.isNotBlank()) {
                putJsonArray("system") {
                    addJsonObject {
                        put("type", "text")
                        put("text", text)
                        // Tools come before the system prompt in what gets cached, so this one
                        // mark covers the whole fixed part of every request.
                        put("cache_control", EPHEMERAL)
                    }
                }
            }
        }
        val declarations = request.tools.orEmpty().flatMap { it.functionDeclarations }
        if (declarations.isNotEmpty()) {
            putJsonArray("tools") { declarations.forEach { add(tool(it)) } }
        }
        put("messages", JsonArray(messages(model, request)))
        if (dropMismatchedThinking) {
            putJsonObject("thinking") {
                put("type", "adaptive")
                putJsonObject("block_binding") { put("prefix_mismatch_behavior", "drop_block") }
            }
        }
    }

    private fun tool(declaration: GeminiFunctionDeclaration) = buildJsonObject {
        put("name", declaration.name)
        put("description", declaration.description)
        put(
            "input_schema",
            declaration.parameters ?: buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            },
        )
    }

    private fun messages(model: String, request: GenerateContentRequest): List<JsonObject> {
        val replay = replayableThinking(model, request.contents)
        val messages = mutableListOf<JsonObject>()
        // The history carries no call ids, so they are derived from position: all that matters
        // is that a result names the call just before it. Trimming never separates the two.
        var callIds = emptyList<String>()
        request.contents.forEachIndexed { index, content ->
            val responses = content.parts.mapNotNull { it.functionResponse }
            when {
                responses.isNotEmpty() -> messages += message(
                    "user",
                    responses.mapIndexed { i, response ->
                        buildJsonObject {
                            put("type", "tool_result")
                            put("tool_use_id", callIds.getOrElse(i) { callId(index, i) })
                            put("content", response.response.toString())
                        }
                    },
                )

                content.role == "model" -> {
                    val (blocks, ids) = modelTurn(index, content, replay)
                    callIds = ids
                    // An assistant turn left with nothing in it (it held only another service's
                    // reasoning) would be refused as empty.
                    if (blocks.isNotEmpty()) messages += message("assistant", blocks)
                }

                else -> userBlocks(content).takeIf { it.isNotEmpty() }?.let { messages += message("user", it) }
            }
        }
        return messages.markLastForCaching()
    }

    private fun message(role: String, blocks: List<JsonObject>) = buildJsonObject {
        put("role", role)
        put("content", JsonArray(blocks))
    }

    /**
     * Which of the history's thinking blocks go back, as (content, part) positions.
     *
     * A block is only valid in the conversation, and for the model, that wrote it, and the API
     * wants the blocks it receives to be an unbroken run: the oldest may be left out, one in the
     * middle may not. So: the blocks this model wrote at the end of the history, up to the
     * first one that another model wrote.
     */
    private fun replayableThinking(model: String, contents: List<GeminiContent>): Set<Pair<Int, Int>> {
        val ours = buildList {
            contents.forEachIndexed { contentIndex, content ->
                content.parts.forEachIndexed { partIndex, part ->
                    val item = part.providerItem ?: return@forEachIndexed
                    if (isThinking(item.item)) add(Triple(contentIndex, partIndex, item.model))
                }
            }
        }
        return ours.takeLastWhile { it.third == model }.mapTo(mutableSetOf()) { it.first to it.second }
    }

    private fun isThinking(block: JsonObject): Boolean =
        (block["type"] as? JsonPrimitive)?.contentOrNull in THINKING_TYPES

    /** What the model said in one turn, in the order it said it, and the call ids used. */
    private fun modelTurn(
        index: Int,
        content: GeminiContent,
        replay: Set<Pair<Int, Int>>,
    ): Pair<List<JsonObject>, List<String>> {
        val ids = mutableListOf<String>()
        val blocks = mutableListOf<JsonObject>()
        content.parts.forEachIndexed { partIndex, part ->
            val thinking = part.providerItem
            when {
                thinking != null -> if ((index to partIndex) in replay) blocks += thinking.item
                part.functionCall != null -> {
                    val id = callId(index, ids.size)
                    ids += id
                    blocks += buildJsonObject {
                        put("type", "tool_use")
                        put("id", id)
                        put("name", part.functionCall.name)
                        put("input", part.functionCall.args)
                    }
                }
                // An empty text block is rejected outright.
                part.thought != true && !part.text.isNullOrBlank() -> blocks += textBlock(part.text)
            }
        }
        return blocks to ids
    }

    private fun callId(contentIndex: Int, callIndex: Int) = "toolu_${contentIndex}_$callIndex"

    private fun textBlock(text: String) = buildJsonObject {
        put("type", "text")
        put("text", text)
    }

    /** Images first, then the words about them: the order Anthropic's vision guide recommends. */
    private fun userBlocks(content: GeminiContent): List<JsonObject> = buildList {
        content.parts.mapNotNull { it.inlineData }.forEach { image ->
            add(
                buildJsonObject {
                    put("type", "image")
                    putJsonObject("source") {
                        put("type", "base64")
                        put("media_type", image.mimeType)
                        put("data", image.data)
                    }
                },
            )
        }
        content.parts.mapNotNull { it.text }.filter { it.isNotBlank() }.forEach { add(textBlock(it)) }
    }

    /**
     * Marks the end of the conversation as a cache point, so what was already sent is read back
     * at a tenth of the price on the next request. Each turn moves the mark forward; the system
     * prompt keeps its own.
     */
    private fun List<JsonObject>.markLastForCaching(): List<JsonObject> {
        val last = lastOrNull() ?: return this
        val blocks = last["content"] as? JsonArray ?: return this
        val tail = blocks.lastOrNull() as? JsonObject ?: return this
        // Thinking blocks cannot carry the mark; the last message of a request is a user's, so
        // this is never one.
        if (isThinking(tail)) return this
        val marked = JsonObject(tail + ("cache_control" to EPHEMERAL))
        val newContent = JsonArray(blocks.dropLast(1) + marked)
        return dropLast(1) + JsonObject(last + ("content" to newContent))
    }

    private val THINKING_TYPES = setOf("thinking", "redacted_thinking")
}

/**
 * Streamed Messages events → the chunks [AiChatOrchestrator] folds together.
 *
 * Text goes straight through so it can be shown as it arrives. A tool call's input comes as
 * JSON fragments and a thinking block as text plus a signature, so those are held until their
 * `content_block_stop` and emitted whole. Usage is put together from `message_start` (the
 * prompt side) and `message_delta` (the running output count) and sent at `message_stop`.
 */
internal class AnthropicAssembler(private val model: String) {

    /** True once the stream said how it ended. Without that it was cut off. */
    var finished = false
        private set

    private class Block(val type: String, val name: String?, val data: String?) {
        val text = StringBuilder()
        val inputJson = StringBuilder()
        val signature = StringBuilder()
    }

    private val blocks = mutableMapOf<Int, Block>()
    private var inputTokens = 0
    private var cacheReadTokens = 0
    private var cacheWriteTokens = 0
    private var outputTokens = 0
    private var stopReason: String? = null

    /** @throws GeminiException when the stream reports a failure or the model declined. */
    fun accept(event: JsonObject): GenerateContentResponse? {
        return when (event.string("type")) {
            "message_start" -> {
                (event["message"] as? JsonObject)?.get("usage")?.let { it as? JsonObject }?.let(::takeUsage)
                null
            }

            "content_block_start" -> {
                val block = event["content_block"] as? JsonObject ?: return null
                val type = block.string("type") ?: return null
                blocks[event.index()] = Block(type, block.string("name"), block.string("data"))
                // A text block may open with its first words already in it.
                block.string("text")?.takeIf { type == "text" && it.isNotEmpty() }?.let { chunk(GeminiPart(text = it)) }
            }

            "content_block_delta" -> {
                val delta = event["delta"] as? JsonObject ?: return null
                val block = blocks[event.index()] ?: return null
                when (delta.string("type")) {
                    "text_delta" -> delta.string("text")?.takeIf { it.isNotEmpty() }
                        ?.let { chunk(GeminiPart(text = it)) }

                    "input_json_delta" -> {
                        delta.string("partial_json")?.let(block.inputJson::append)
                        null
                    }

                    "thinking_delta" -> {
                        delta.string("thinking")?.let(block.text::append)
                        null
                    }

                    "signature_delta" -> {
                        delta.string("signature")?.let(block.signature::append)
                        null
                    }

                    else -> null
                }
            }

            "content_block_stop" -> blocks.remove(event.index())?.let(::finish)

            "message_delta" -> {
                (event["delta"] as? JsonObject)?.string("stop_reason")?.let { stopReason = it }
                (event["usage"] as? JsonObject)?.let(::takeUsage)
                null
            }

            "message_stop" -> {
                finished = true
                if (stopReason == "refusal") throw GeminiException.Refused("the model declined to answer")
                GenerateContentResponse(usageMetadata = usage())
            }

            "error" -> {
                val error = event["error"] as? JsonObject
                throw AnthropicErrors.mapStreamError(error?.string("type"), error?.string("message"))
            }

            // ping, and event types added later: the API says to expect more.
            else -> null
        }
    }

    private fun finish(block: Block): GenerateContentResponse? = when (block.type) {
        "tool_use" -> chunk(
            GeminiPart(
                // Malformed or cut-off arguments go through as empty, so validation reports
                // what is missing and the model gets a chance to repair it, instead of the
                // whole turn failing.
                functionCall = GeminiFunctionCall(
                    block.name.orEmpty(),
                    runCatching { Json.parseToJsonElement(block.inputJson.toString().ifBlank { "{}" }) as? JsonObject }
                        .getOrNull() ?: JsonObject(emptyMap()),
                ),
                thoughtSignature = FOREIGN_CALL_SIGNATURE,
            ),
        )

        // Without its signature a thinking block cannot be sent back, so there is nothing to keep.
        "thinking" -> block.signature.takeIf { it.isNotEmpty() }?.let {
            val item = buildJsonObject {
                put("type", "thinking")
                put("thinking", block.text.toString())
                put("signature", it.toString())
            }
            chunk(GeminiPart(thought = true, providerItem = ProviderItem(model, item)))
        }

        "redacted_thinking" -> block.data?.let {
            val item = buildJsonObject {
                put("type", "redacted_thinking")
                put("data", it)
            }
            chunk(GeminiPart(thought = true, providerItem = ProviderItem(model, item)))
        }

        else -> null
    }

    private fun takeUsage(usage: JsonObject) {
        usage.int("input_tokens")?.let { inputTokens = it }
        usage.int("cache_read_input_tokens")?.let { cacheReadTokens = it }
        usage.int("cache_creation_input_tokens")?.let { cacheWriteTokens = it }
        // Cumulative, so the last one is the total.
        usage.int("output_tokens")?.let { outputTokens = it }
    }

    /** `input_tokens` leaves out what was read from or written to the cache; the prompt is all three. */
    private fun usage(): GeminiUsageMetadata {
        val prompt = inputTokens + cacheReadTokens + cacheWriteTokens
        return GeminiUsageMetadata(
            promptTokenCount = prompt,
            cachedContentTokenCount = cacheReadTokens,
            // Thinking is inside output_tokens and not reported apart.
            candidatesTokenCount = outputTokens,
            totalTokenCount = prompt + outputTokens,
        )
    }

    private fun chunk(part: GeminiPart) = GenerateContentResponse(
        candidates = listOf(GeminiCandidate(content = GeminiContent(role = "model", parts = listOf(part)))),
    )

    private fun JsonObject.index(): Int = int("index") ?: -1

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
}
