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

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * Anthropic's Messages API, as far as the assistant uses it. The shapes below follow what
 * Anthropic documents (request blocks, the streaming events, the error body); what the real
 * service sends is checked against a live key before this is relied on, and those recordings
 * belong here when taken.
 */
class AnthropicClientTest {

    private val endpoint = CustomEndpoint("https://api.anthropic.com/v1", "sk-ant-test", "claude-test")
    private val requests = mutableListOf<HttpRequestData>()

    private fun client(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
        headers: io.ktor.http.Headers = headersOf(),
    ) = AnthropicClient(
        HttpClient(
            MockEngine { request ->
                requests += request
                respond(body, status, headers)
            },
        ) { install(HttpTimeout) },
    )

    private val hi = GenerateContentRequest(
        contents = listOf(GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi")))),
    )

    /** Anthropic's framing: a named event, then its data. Only the data is read. */
    private fun sse(vararg payloads: String) = payloads.joinToString("") { payload ->
        val name = Json.parseToJsonElement(payload).jsonObject.getValue("type").jsonPrimitive.content
        "event: $name\ndata: $payload\n\n"
    }

    private fun obj(text: String) = Json.parseToJsonElement(text) as JsonObject

    private fun body(
        request: GenerateContentRequest,
        model: String = "claude-test",
        drop: Boolean = false,
    ) = AnthropicMapper.toRequestBody(model, request, drop)

    private fun messages(body: JsonObject) = body.getValue("messages").jsonArray.map { it.jsonObject }

    private fun blocks(message: JsonObject) = message.getValue("content").jsonArray.map { it.jsonObject }

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    private val messageStart = """{"type":"message_start","message":{"id":"msg_1","type":"message","role":"assistant",
        "model":"claude-test","content":[],"stop_reason":null,"usage":{"input_tokens":120,
        "cache_creation_input_tokens":30,"cache_read_input_tokens":1000,"output_tokens":1}}}""".replace("\n", "")

    /** How a turn that ended in a tool call ends. */
    private val messageEnd = arrayOf(
        """{"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":50}}""",
        """{"type":"message_stop"}""",
    )

    // --- the request ---

    @Test
    fun `a request carries the model, a token ceiling, the cached system prompt and flat tools`() {
        val sent = body(
            GenerateContentRequest(
                contents = hi.contents,
                systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = "be brief"))),
                tools = AiTools.tools(),
            ),
        )

        assertEquals("claude-test", sent.str("model"))
        assertEquals(AnthropicMapper.MAX_TOKENS.toString(), sent.str("max_tokens"))
        assertEquals("true", sent.str("stream"))
        val system = sent.getValue("system").jsonArray.single().jsonObject
        assertEquals("be brief", system.str("text"))
        assertEquals("ephemeral", system.getValue("cache_control").jsonObject.str("type"))
        val tool = sent.getValue("tools").jsonArray[0].jsonObject
        assertEquals(AiTools.CREATE_FLOW, tool.str("name"))
        assertTrue("input_schema" in tool)
        assertFalse("parameters" in tool)
        // Left unsaid, the model decides when to think, which is what these models do anyway.
        assertFalse("thinking" in sent)
        assertFalse("temperature" in sent)
        assertFalse("tool_choice" in sent)
    }

    @Test
    fun `the end of the conversation is marked for the cache, and nothing else in it is`() {
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "first"))),
                    GeminiContent(role = "model", parts = listOf(GeminiPart(text = "answer"))),
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "second"))),
                ),
            ),
        )

        val all = messages(sent).flatMap { blocks(it) }
        assertEquals(listOf(false, false, true), all.map { "cache_control" in it })
    }

    @Test
    fun `a call and its answer are paired by id, and all answers of one step share a message`() {
        val args = buildJsonObject { put("query", "x") }
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                    GeminiContent(
                        role = "model",
                        parts = listOf(
                            GeminiPart(text = "Let me look."),
                            GeminiPart(functionCall = GeminiFunctionCall("a", args)),
                            GeminiPart(functionCall = GeminiFunctionCall("b", args)),
                        ),
                    ),
                    GeminiContent(
                        role = "user",
                        parts = listOf(
                            GeminiPart(functionResponse = GeminiFunctionResponse("a", buildJsonObject { put("n", 1) })),
                            GeminiPart(functionResponse = GeminiFunctionResponse("b", buildJsonObject { put("n", 2) })),
                        ),
                    ),
                ),
            ),
        )

        val all = messages(sent)
        assertEquals(listOf("user", "assistant", "user"), all.map { it.str("role") })
        val assistant = blocks(all[1])
        assertEquals(listOf("text", "tool_use", "tool_use"), assistant.map { it.str("type") })
        assertEquals("""{"query":"x"}""", assistant[1].getValue("input").toString())
        val results = blocks(all[2])
        assertEquals(listOf("tool_result", "tool_result"), results.map { it.str("type") })
        val callIds = assistant.drop(1).map { it.str("id") }
        assertEquals(2, callIds.distinct().size)
        assertEquals(callIds, results.map { it.str("tool_use_id") }, "each result names the call it answers")
        assertTrue(callIds.all { Regex("^[a-zA-Z0-9_-]+$").matches(it) })
        assertEquals("""{"n":1}""", results[0].str("content"))
    }

    @Test
    fun `empty text and Gemini's own thought summaries are never sent`() {
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                    GeminiContent(
                        role = "model",
                        parts = listOf(
                            GeminiPart(text = "my private thinking", thought = true),
                            GeminiPart(text = "   "),
                            GeminiPart(text = "hello"),
                        ),
                    ),
                    // Nothing sayable left in this turn: the API refuses an empty message.
                    GeminiContent(role = "model", parts = listOf(GeminiPart(text = "", thought = true))),
                ),
            ),
        )

        val all = messages(sent)
        assertEquals(listOf("user", "assistant"), all.map { it.str("role") })
        assertEquals(listOf("hello"), blocks(all[1]).map { it.str("text") })
    }

    @Test
    fun `an attached image goes ahead of the words as base64`() {
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(
                        role = "user",
                        parts = listOf(GeminiPart(text = "what is this"), GeminiPart(inlineData = GeminiBlob("image/jpeg", "QUJD"))),
                    ),
                ),
            ),
        )

        val content = blocks(messages(sent).single())
        assertEquals(listOf("image", "text"), content.map { it.str("type") })
        val source = content[0].getValue("source").jsonObject
        assertEquals("base64", source.str("type"))
        assertEquals("image/jpeg", source.str("media_type"))
        assertEquals("QUJD", source.str("data"))
    }

    // --- thinking blocks sent back ---

    private val thinking = obj("""{"type":"thinking","thinking":"","signature":"sig-1"}""")
    private val redacted = obj("""{"type":"redacted_thinking","data":"opaque"}""")

    private fun turn(vararg parts: GeminiPart) = GeminiContent(role = "model", parts = parts.toList())

    private fun thought(model: String, item: JsonObject) = GeminiPart(thought = true, providerItem = ProviderItem(model, item))

    @Test
    fun `thinking goes back unchanged and first, written by this model`() {
        val args = buildJsonObject { put("query", "x") }
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                    turn(
                        thought("claude-test", thinking),
                        thought("claude-test", redacted),
                        GeminiPart(functionCall = GeminiFunctionCall("a", args)),
                    ),
                    GeminiContent(
                        role = "user",
                        parts = listOf(GeminiPart(functionResponse = GeminiFunctionResponse("a", buildJsonObject {}))),
                    ),
                ),
            ),
        )

        val assistant = blocks(messages(sent)[1])
        assertEquals(listOf("thinking", "redacted_thinking", "tool_use"), assistant.map { it.str("type") })
        assertEquals(thinking, assistant[0])
        assertEquals(redacted, assistant[1])
    }

    @Test
    fun `thinking written by another model is left out, whatever service wrote it`() {
        val reasoning = obj("""{"type":"reasoning","id":"rs_1","encrypted_content":"abc"}""")
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                    turn(thought("other-claude", thinking), GeminiPart(text = "one")),
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "again"))),
                    turn(thought("gpt-test", reasoning), GeminiPart(text = "two")),
                ),
            ),
        )

        val assistants = messages(sent).filter { it.str("role") == "assistant" }
        assertEquals(listOf(listOf("text"), listOf("text")), assistants.map { a -> blocks(a).map { it.str("type") } })
    }

    @Test
    fun `thinking goes back as one unbroken run, so only what follows the other model's last turn`() {
        // Claude X wrote turns 1 and 3, Claude Y turn 2. Sending 1 and 3 while skipping 2 would
        // leave a gap in the middle, which the API refuses; the oldest may be left out.
        val sent = body(
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "a"))),
                    turn(thought("x", thinking), GeminiPart(text = "1")),
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "b"))),
                    turn(thought("y", thinking), GeminiPart(text = "2")),
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "c"))),
                    turn(thought("x", redacted), GeminiPart(text = "3")),
                ),
            ),
            model = "x",
        )

        val assistants = messages(sent).filter { it.str("role") == "assistant" }
        assertEquals(
            listOf(listOf("text"), listOf("text"), listOf("redacted_thinking", "text")),
            assistants.map { a -> blocks(a).map { it.str("type") } },
        )
    }

    @Test
    fun `asking for mismatched thinking to be dropped is the only time thinking is configured`() {
        val plain = body(hi)
        val dropping = body(hi, drop = true)

        assertFalse("thinking" in plain)
        val config = dropping.getValue("thinking").jsonObject
        assertEquals("adaptive", config.str("type"))
        assertEquals("drop_block", config.getValue("block_binding").jsonObject.str("prefix_mismatch_behavior"))
    }

    // --- the stream ---

    @Test
    fun `text arrives as it streams, and a block that opens with words keeps them`() {
        val assembler = AnthropicAssembler("claude-test")

        assertNull(assembler.accept(obj("""{"type":"message_start","message":{"usage":{"input_tokens":1}}}""")))
        assertEquals(
            "Hi",
            assembler.accept(obj("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":"Hi"}}"""))!!
                .parts.single().text,
        )
        assertEquals(
            " there",
            assembler.accept(obj("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":" there"}}"""))!!
                .parts.single().text,
        )
        assertNull(assembler.accept(obj("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":""}}""")))
        assertNull(assembler.accept(obj("""{"type":"ping"}""")))
        assertNull(assembler.accept(obj("""{"type":"something_new","index":3}""")))
        assertNull(assembler.accept(obj("""{"type":"content_block_stop","index":0}""")))
    }

    @Test
    fun `a tool call's input is held until the block closes, then parsed`() {
        val assembler = AnthropicAssembler("claude-test")
        assembler.accept(
            obj("""{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"search_installed_apps","input":{}}}"""),
        )
        assertNull(
            assembler.accept(
                obj("""{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"query\": \"spo"}}"""),
            ),
        )
        assertNull(
            assembler.accept(
                obj("""{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"tify\"}"}}"""),
            ),
        )

        val part = assembler.accept(obj("""{"type":"content_block_stop","index":1}"""))!!.parts.single()

        assertEquals("search_installed_apps", part.functionCall!!.name)
        assertEquals("spotify", part.functionCall.args.getValue("query").jsonPrimitive.content)
        assertEquals("skip_thought_signature_validator", part.thoughtSignature)
    }

    @Test
    fun `a call without input, or with cut-off input, becomes an empty call the model can repair`() {
        fun call(vararg fragments: String): GeminiFunctionCall {
            val assembler = AnthropicAssembler("claude-test")
            assembler.accept(obj("""{"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"t","name":"create_flow","input":{}}}"""))
            fragments.forEach {
                assembler.accept(
                    buildJsonObject {
                        put("type", "content_block_delta")
                        put("index", 0)
                        put("delta", buildJsonObject { put("type", "input_json_delta"); put("partial_json", it) })
                    },
                )
            }
            return assembler.accept(obj("""{"type":"content_block_stop","index":0}"""))!!.parts.single().functionCall!!
        }

        assertTrue(call().args.isEmpty())
        assertTrue(call("{\"na").args.isEmpty())
        assertEquals("create_flow", call("{\"na").name)
    }

    @Test
    fun `a thinking block is kept whole, with its signature, and tied to the model`() {
        val assembler = AnthropicAssembler("claude-test")
        assembler.accept(obj("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}"""))
        assertNull(assembler.accept(obj("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}}""")))
        assertNull(assembler.accept(obj("""{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"AB"}}""")))
        assertNull(assembler.accept(obj("""{"type":"content_block_delta","index":0,"delta":{"type":"signature_delta","signature":"CD"}}""")))

        val part = assembler.accept(obj("""{"type":"content_block_stop","index":0}"""))!!.parts.single()

        assertEquals(true, part.thought)
        assertNull(part.text, "never shown as the assistant's words")
        assertEquals("claude-test", part.providerItem!!.model)
        assertEquals(obj("""{"type":"thinking","thinking":"Hmm","signature":"ABCD"}"""), part.providerItem.item)
    }

    @Test
    fun `thinking with no signature cannot be sent back, so it is not kept`() {
        val assembler = AnthropicAssembler("claude-test")
        assembler.accept(obj("""{"type":"content_block_start","index":0,"content_block":{"type":"thinking","thinking":""}}"""))
        assembler.accept(obj("""{"type":"content_block_delta","index":0,"delta":{"type":"thinking_delta","thinking":"Hmm"}}"""))

        assertNull(assembler.accept(obj("""{"type":"content_block_stop","index":0}""")))
    }

    @Test
    fun `redacted thinking is kept as it came`() {
        val assembler = AnthropicAssembler("claude-test")
        assembler.accept(obj("""{"type":"content_block_start","index":0,"content_block":{"type":"redacted_thinking","data":"opaque"}}"""))

        val part = assembler.accept(obj("""{"type":"content_block_stop","index":0}"""))!!.parts.single()

        assertEquals(redacted, part.providerItem!!.item)
    }

    @Test
    fun `usage counts the cache on both sides of input and takes the final output count`() {
        val assembler = AnthropicAssembler("claude-test")
        assembler.accept(obj(messageStart))
        assembler.accept(obj("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":50}}"""))

        val usage = assembler.accept(obj("""{"type":"message_stop"}"""))!!.usageMetadata!!

        // input_tokens is only what came after the last cache point: the prompt is all three.
        assertEquals(120 + 30 + 1000, usage.promptTokenCount)
        assertEquals(1000, usage.cachedContentTokenCount)
        assertEquals(50, usage.candidatesTokenCount)
        assertEquals(120 + 30 + 1000 + 50, usage.totalTokenCount)
        assertTrue(assembler.finished)
    }

    @Test
    fun `a refusal is its own error, not an empty answer`() {
        val assembler = AnthropicAssembler("claude-test")
        assembler.accept(obj("""{"type":"message_delta","delta":{"stop_reason":"refusal"},"usage":{"output_tokens":3}}"""))

        assertThrows<GeminiException.Refused> { assembler.accept(obj("""{"type":"message_stop"}""")) }
    }

    @Test
    fun `failures inside the stream become the same errors HTTP ones do`() {
        fun failure(type: String, message: String) = assertThrows<GeminiException> {
            AnthropicAssembler("m").accept(obj("""{"type":"error","error":{"type":"$type","message":"$message"}}"""))
        }

        assertInstanceOf(GeminiException.Unavailable::class.java, failure("overloaded_error", "Overloaded"))
        assertInstanceOf(GeminiException.RateLimited::class.java, failure("rate_limit_error", "slow down"))
        assertTrue((failure("billing_error", "pay up") as GeminiException.RateLimited).noQuota)
        assertInstanceOf(GeminiException.InvalidKey::class.java, failure("authentication_error", "bad key"))
        assertEquals("Overloaded", failure("overloaded_error", "Overloaded").message)
    }

    // --- the client ---

    private val reply = sse(
        messageStart,
        """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
        """{"type":"ping"}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Looking"}}""",
        """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":" now"}}""",
        """{"type":"content_block_stop","index":0}""",
        """{"type":"content_block_start","index":1,"content_block":{"type":"tool_use","id":"toolu_1","name":"search_installed_apps","input":{}}}""",
        """{"type":"content_block_delta","index":1,"delta":{"type":"input_json_delta","partial_json":"{\"query\":\"x\"}"}}""",
        """{"type":"content_block_stop","index":1}""",
        *messageEnd,
    )

    @Test
    fun `a whole reply streams out as text then a call then usage`() = runTest {
        val chunks = client(reply).streamGenerateContent(endpoint, hi).toList()

        assertEquals(listOf("Looking", " now"), chunks.mapNotNull { it.parts.firstOrNull()?.text })
        assertEquals("search_installed_apps", chunks.mapNotNull { it.parts.firstOrNull()?.functionCall }.single().name)
        assertEquals(1200, chunks.last().usageMetadata!!.totalTokenCount)
    }

    @Test
    fun `the request goes to the messages endpoint with the key and a pinned version`() = runTest {
        client(reply).streamGenerateContent(endpoint, hi).toList()

        val request = requests.single()
        assertEquals("https://api.anthropic.com/v1/messages", request.url.toString())
        assertEquals("Bearer sk-ant-test", request.headers[HttpHeaders.Authorization])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
        assertNull(request.headers["anthropic-beta"], "no beta unless it is needed")
        val sent = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
        assertEquals("claude-test", sent.str("model"))
    }

    @Test
    fun `a stream that stops without saying so is a dropped connection, not an answer`() = runTest {
        val body = sse(
            messageStart,
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"half an ans"}}""",
        )

        assertThrows<GeminiException.Network> { client(body).streamGenerateContent(endpoint, hi).toList() }
    }

    @Test
    fun `an error in the middle of a stream is raised`() = runTest {
        val body = sse(
            messageStart,
            """{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""",
        )

        assertThrows<GeminiException.Unavailable> { client(body).streamGenerateContent(endpoint, hi).toList() }
    }

    // --- errors ---

    private fun errorBody(type: String, message: String) =
        """{"type":"error","error":{"type":"$type","message":"$message"},"request_id":"req_1"}"""

    @Test
    fun `an HTTP error becomes the exception the rest of the app already handles`() {
        fun map(status: Int, type: String, message: String = "msg", retryAfter: String? = null) =
            AnthropicErrors.mapHttpError(status, errorBody(type, message), retryAfter)

        assertInstanceOf(GeminiException.InvalidKey::class.java, map(401, "authentication_error"))
        assertInstanceOf(GeminiException.InvalidKey::class.java, map(403, "permission_error"))
        assertInstanceOf(GeminiException.ModelNotFound::class.java, map(404, "not_found_error"))
        assertInstanceOf(GeminiException.Unavailable::class.java, map(529, "overloaded_error"))
        assertInstanceOf(GeminiException.Unavailable::class.java, map(500, "api_error"))
        assertInstanceOf(GeminiException.Unavailable::class.java, map(504, "timeout_error"))
        assertInstanceOf(GeminiException.Unknown::class.java, map(413, "request_too_large"))
        assertInstanceOf(GeminiException.Unknown::class.java, map(400, "invalid_request_error", "bad field"))
        assertEquals("msg", map(401, "authentication_error").message)
    }

    @Test
    fun `an empty balance is out of credit, whether it comes as a 402 or as the 400 Anthropic sends`() {
        val billing = AnthropicErrors.mapHttpError(402, errorBody("billing_error", "Check your billing"), null)
        assertTrue((billing as GeminiException.RateLimited).noQuota)

        val balance = AnthropicErrors.mapHttpError(
            400,
            errorBody("invalid_request_error", "Your credit balance is too low to access the Anthropic API."),
            null,
        )
        assertTrue((balance as GeminiException.RateLimited).noQuota)
    }

    @Test
    fun `a rate limit says when to come back, and a spend cap, which does not, is not waited out`() {
        val limited = AnthropicErrors.mapHttpError(429, errorBody("rate_limit_error", "slow down"), "12")
        assertEquals(12_000L, (limited as GeminiException.RateLimited).retryAfterMillis)
        assertFalse(limited.noQuota)

        val capped = AnthropicErrors.mapHttpError(429, errorBody("rate_limit_error", "spend cap"), null)
        assertTrue((capped as GeminiException.RateLimited).noQuota)
    }

    @Test
    fun `an HTTP error from the stream endpoint is raised before anything is emitted`() = runTest {
        val error = assertThrows<GeminiException.InvalidKey> {
            client(errorBody("authentication_error", "invalid x-api-key"), HttpStatusCode.Unauthorized)
                .streamGenerateContent(endpoint, hi).toList()
        }
        assertEquals("invalid x-api-key", error.message)
    }

    // --- thinking that no longer fits ---

    private val mismatch = errorBody(
        "invalid_request_error",
        "messages.1.content.0: Invalid `signature` in `thinking` block. The block is bound to a different conversation.",
    )

    @Test
    fun `a thinking block that no longer fits is asked to be dropped, once, and the reply carries on`() = runTest {
        var calls = 0
        val client = AnthropicClient(
            HttpClient(
                MockEngine { request ->
                    requests += request
                    if (calls++ == 0) respond(mismatch, HttpStatusCode.BadRequest, headersOf()) else respond(reply, HttpStatusCode.OK, headersOf())
                },
            ) { install(HttpTimeout) },
        )

        val chunks = client.streamGenerateContent(endpoint, hi).toList()

        assertEquals(2, requests.size)
        assertNull(requests[0].headers["anthropic-beta"])
        assertEquals("thinking-binding-controls-2026-08-01", requests[1].headers["anthropic-beta"])
        val retried = Json.parseToJsonElement((requests[1].body as TextContent).text).jsonObject
        assertEquals(
            "drop_block",
            retried.getValue("thinking").jsonObject.getValue("block_binding").jsonObject.str("prefix_mismatch_behavior"),
        )
        assertEquals("Looking", chunks.first().parts.single().text)
    }

    @Test
    fun `when dropping does not help the error is shown, not retried again`() = runTest {
        val client = AnthropicClient(
            HttpClient(
                MockEngine { request ->
                    requests += request
                    respond(mismatch, HttpStatusCode.BadRequest, headersOf())
                },
            ) { install(HttpTimeout) },
        )

        assertThrows<GeminiException.Unknown> { client.streamGenerateContent(endpoint, hi).toList() }
        assertEquals(2, requests.size)
    }

    @Test
    fun `no other 400 is retried`() = runTest {
        assertThrows<GeminiException.Unknown> {
            client(errorBody("invalid_request_error", "max_tokens: too large"), HttpStatusCode.BadRequest)
                .streamGenerateContent(endpoint, hi).toList()
        }
        assertEquals(1, requests.size)
    }
}
