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
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/**
 * OpenAI's Responses API, as far as the assistant uses it. The event shapes below are the ones
 * OpenAI documents (`response.output_text.delta`, `response.output_item.done`,
 * `response.completed`, `response.failed`, `error`); what the real service sends is checked
 * against a live key before this is relied on, and those recordings belong here when taken.
 */
class OpenAiResponsesClientTest {

    private val endpoint = CustomEndpoint("https://api.openai.com/v1", "sk-test", "gpt-test")
    private var lastRequest: HttpRequestData? = null

    private fun client(
        body: String,
        status: HttpStatusCode = HttpStatusCode.OK,
    ) = OpenAiResponsesClient(
        HttpClient(
            MockEngine { request ->
                lastRequest = request
                respond(body, status, headersOf())
            },
        ) { install(HttpTimeout) },
    )

    private val hi = GenerateContentRequest(
        contents = listOf(GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi")))),
    )

    private fun sse(vararg payloads: String) = payloads.joinToString("\n\n") { "data: $it" } + "\n\n"

    private fun obj(text: String) = Json.parseToJsonElement(text) as JsonObject

    private val completed = """{"type":"response.completed","response":{"usage":{"input_tokens":120,
        "input_tokens_details":{"cached_tokens":100},"output_tokens":50,
        "output_tokens_details":{"reasoning_tokens":30},"total_tokens":170}}}""".replace("\n", "")

    // --- the request ---

    @Test
    fun `a request is not stored, carries the instructions, and describes tools flat`() {
        val body = OpenAiResponsesMapper.toRequestBody(
            "gpt-test",
            GenerateContentRequest(
                contents = hi.contents,
                systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = "be brief"))),
                tools = AiTools.tools(),
            ),
        )

        assertEquals("gpt-test", body.getValue("model").jsonPrimitive.content)
        assertEquals("true", body.getValue("stream").jsonPrimitive.content)
        assertEquals("false", body.getValue("store").jsonPrimitive.content)
        assertEquals("be brief", body.getValue("instructions").jsonPrimitive.content)
        val tool = body.getValue("tools").jsonArray[0].jsonObject
        assertEquals("function", tool.getValue("type").jsonPrimitive.content)
        // Flat: Chat Completions nests these under "function", the Responses API does not.
        assertEquals(AiTools.CREATE_FLOW, tool.getValue("name").jsonPrimitive.content)
        assertTrue("parameters" in tool)
        assertFalse("function" in tool)
        assertEquals("false", tool.getValue("strict").jsonPrimitive.content)
        val message = body.getValue("input").jsonArray[0].jsonObject
        assertEquals("user", message.getValue("role").jsonPrimitive.content)
        assertEquals("hi", message.getValue("content").jsonPrimitive.content)
    }

    @Test
    fun `a call and its answer are replayed as paired items, in order, with the reasoning first`() {
        val args = buildJsonObject { put("query", "x") }
        val reasoning = obj("""{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"abc"}""")
        val body = OpenAiResponsesMapper.toRequestBody(
            "gpt-test",
            GenerateContentRequest(
                contents = listOf(
                    GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                    GeminiContent(
                        role = "model",
                        parts = listOf(
                            GeminiPart(thought = true, providerItem = ProviderItem("gpt-test", reasoning)),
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

        val input = body.getValue("input").jsonArray.map { it.jsonObject }
        assertEquals(
            listOf("user", "reasoning", "function_call", "function_call", "function_call_output", "function_call_output"),
            input.map { it["type"]?.jsonPrimitive?.content ?: it.getValue("role").jsonPrimitive.content },
        )
        assertEquals(reasoning, input[1])
        val callIds = input.filter { it["type"]?.jsonPrimitive?.content == "function_call" }
            .map { it.getValue("call_id").jsonPrimitive.content }
        val outputIds = input.filter { it["type"]?.jsonPrimitive?.content == "function_call_output" }
            .map { it.getValue("call_id").jsonPrimitive.content }
        assertEquals(2, callIds.distinct().size)
        assertEquals(callIds, outputIds, "each answer names the call it answers")
        assertEquals("""{"query":"x"}""", input[2].getValue("arguments").jsonPrimitive.content)
        assertEquals("""{"n":1}""", input[4].getValue("output").jsonPrimitive.content)
    }

    @Test
    fun `reasoning written by another model is not replayed to this one`() {
        val reasoning = obj("""{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"abc"}""")
        val history = GenerateContentRequest(
            contents = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                GeminiContent(
                    role = "model",
                    parts = listOf(
                        GeminiPart(thought = true, providerItem = ProviderItem("other-model", reasoning)),
                        GeminiPart(text = "hello"),
                    ),
                ),
            ),
        )

        val input = OpenAiResponsesMapper.toRequestBody("gpt-test", history).getValue("input").jsonArray
            .map { it.jsonObject }

        assertEquals(listOf("user", "assistant"), input.map { it.getValue("role").jsonPrimitive.content })
        assertEquals("hello", input[1].getValue("content").jsonPrimitive.content)
    }

    @Test
    fun `Gemini's own reasoning summaries are not sent as the assistant's words`() {
        val history = GenerateContentRequest(
            contents = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                GeminiContent(
                    role = "model",
                    parts = listOf(GeminiPart(text = "my private thinking", thought = true), GeminiPart(text = "hello")),
                ),
            ),
        )

        val input = OpenAiResponsesMapper.toRequestBody("gpt-test", history).getValue("input").jsonArray
        assertEquals("hello", input[1].jsonObject.getValue("content").jsonPrimitive.content)
    }

    @Test
    fun `an attached image goes as an input_image data url`() {
        val history = GenerateContentRequest(
            contents = listOf(
                GeminiContent(
                    role = "user",
                    parts = listOf(GeminiPart(text = "what is this"), GeminiPart(inlineData = GeminiBlob("image/jpeg", "QUJD"))),
                ),
            ),
        )

        val content = OpenAiResponsesMapper.toRequestBody("gpt-test", history)
            .getValue("input").jsonArray[0].jsonObject.getValue("content").jsonArray.map { it.jsonObject }

        assertEquals("input_text", content[0].getValue("type").jsonPrimitive.content)
        assertEquals("input_image", content[1].getValue("type").jsonPrimitive.content)
        assertEquals("data:image/jpeg;base64,QUJD", content[1].getValue("image_url").jsonPrimitive.content)
    }

    // --- the stream ---

    @Test
    fun `text arrives as it streams`() {
        val assembler = OpenAiResponsesAssembler("gpt-test")

        val chunk = assembler.accept(obj("""{"type":"response.output_text.delta","delta":"Hel"}"""))

        assertEquals("Hel", chunk!!.parts.single().text)
        assertNull(assembler.accept(obj("""{"type":"response.output_text.delta","delta":""}""")))
        assertNull(assembler.accept(obj("""{"type":"response.created","response":{}}""")))
    }

    @Test
    fun `a finished function call comes with its arguments parsed`() {
        val assembler = OpenAiResponsesAssembler("gpt-test")

        val part = assembler.accept(
            obj(
                """{"type":"response.output_item.done","output_index":1,"item":{"type":"function_call",
                "id":"fc_1","call_id":"call_9","name":"search_installed_apps","arguments":"{\"query\":\"spotify\"}"}}""",
            ),
        )!!.parts.single()

        assertEquals("search_installed_apps", part.functionCall!!.name)
        assertEquals("spotify", part.functionCall.args.getValue("query").jsonPrimitive.content)
        assertEquals("skip_thought_signature_validator", part.thoughtSignature)
    }

    @Test
    fun `malformed arguments become an empty call so the model can repair it`() {
        val part = OpenAiResponsesAssembler("gpt-test").accept(
            obj("""{"type":"response.output_item.done","item":{"type":"function_call","name":"create_flow","arguments":"{\"na"}}"""),
        )!!.parts.single()

        assertEquals("create_flow", part.functionCall!!.name)
        assertTrue(part.functionCall.args.isEmpty())
    }

    @Test
    fun `a reasoning item is kept with its model only when it can be replayed`() {
        val assembler = OpenAiResponsesAssembler("gpt-test")

        val kept = assembler.accept(
            obj("""{"type":"response.output_item.done","item":{"type":"reasoning","id":"rs_1","summary":[],"encrypted_content":"abc"}}"""),
        )!!.parts.single()
        val dropped = assembler.accept(
            obj("""{"type":"response.output_item.done","item":{"type":"reasoning","id":"rs_2","summary":[]}}"""),
        )

        assertEquals("gpt-test", kept.providerItem!!.model)
        assertEquals("rs_1", kept.providerItem.item.getValue("id").jsonPrimitive.content)
        assertEquals(true, kept.thought)
        assertNull(dropped, "no encrypted content, nothing a stateless request could use")
    }

    @Test
    fun `usage splits reasoning out of the output, and says where cached tokens went`() {
        val assembler = OpenAiResponsesAssembler("gpt-test")

        val usage = assembler.accept(obj(completed))!!.usageMetadata!!

        assertEquals(120, usage.promptTokenCount)
        assertEquals(100, usage.cachedContentTokenCount)
        assertEquals(20, usage.candidatesTokenCount)
        assertEquals(30, usage.thoughtsTokenCount)
        assertEquals(170, usage.totalTokenCount)
        assertTrue(assembler.finished)
    }

    @Test
    fun `failures inside the stream become the same errors HTTP ones do`() {
        fun failure(payload: String) = assertThrows<GeminiException> {
            OpenAiResponsesAssembler("m").accept(obj(payload))
        }

        assertInstanceOf(
            GeminiException.RateLimited::class.java,
            failure("""{"type":"response.failed","response":{"error":{"code":"rate_limit_exceeded","message":"slow down"}}}"""),
        )
        assertInstanceOf(
            GeminiException.Unavailable::class.java,
            failure("""{"type":"response.failed","response":{"error":{"code":"server_error","message":"oops"}}}"""),
        )
        val quota = failure("""{"type":"error","code":"insufficient_quota","message":"no credit"}""")
        assertTrue((quota as GeminiException.RateLimited).noQuota)
        assertEquals("no credit", quota.message)
    }

    // --- the client ---

    @Test
    fun `a whole reply streams out as text then a call then usage`() = runTest {
        val body = sse(
            """{"type":"response.created","response":{}}""",
            """{"type":"response.output_text.delta","delta":"Looking"}""",
            """{"type":"response.output_text.delta","delta":" now"}""",
            """{"type":"response.output_item.done","item":{"type":"function_call","name":"search_installed_apps","arguments":"{\"query\":\"x\"}"}}""",
            completed,
        )

        val chunks = client(body).streamGenerateContent(endpoint, hi).toList()

        assertEquals(listOf("Looking", " now"), chunks.mapNotNull { it.parts.firstOrNull()?.text })
        assertEquals("search_installed_apps", chunks.mapNotNull { it.parts.firstOrNull()?.functionCall }.single().name)
        assertEquals(170, chunks.last().usageMetadata!!.totalTokenCount)
    }

    @Test
    fun `the request goes to the responses endpoint with the key and no storage`() = runTest {
        client(sse(completed)).streamGenerateContent(endpoint, hi).toList()

        val request = lastRequest!!
        assertEquals("https://api.openai.com/v1/responses", request.url.toString())
        assertEquals("Bearer sk-test", request.headers[HttpHeaders.Authorization])
        val sent = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
        assertEquals("false", sent.getValue("store").jsonPrimitive.content)
    }

    @Test
    fun `a stream that stops without saying so is a dropped connection, not an answer`() = runTest {
        val body = sse("""{"type":"response.output_text.delta","delta":"half an ans"}""")

        val error = assertThrows<GeminiException.Network> {
            client(body).streamGenerateContent(endpoint, hi).toList()
        }
        assertNotNull(error.message)
    }

    @Test
    fun `an HTTP error is mapped like the other OpenAI-style services map theirs`() = runTest {
        val quota = assertThrows<GeminiException.RateLimited> {
            client(
                """{"error":{"message":"You exceeded your current quota","type":"insufficient_quota","code":"insufficient_quota"}}""",
                HttpStatusCode.TooManyRequests,
            ).streamGenerateContent(endpoint, hi).toList()
        }
        assertTrue(quota.noQuota)

        assertThrows<GeminiException.InvalidKey> {
            client("""{"error":{"message":"Incorrect API key"}}""", HttpStatusCode.Unauthorized)
                .streamGenerateContent(endpoint, hi).toList()
        }
    }

    @Test
    fun `Chat Completions telling a model to use the Responses API is its own error`() {
        val message = "Function tools with reasoning_effort are not supported for gpt-6-luna in /v1/chat/completions. " +
            "Please use /v1/responses instead, or set reasoning_effort to 'none'."
        val error = OpenAiErrors.mapHttpError(400, """{"error":{"message":"$message"}}""", null)

        assertInstanceOf(GeminiException.NeedsResponsesApi::class.java, error)
        assertEquals(message, error.message)
        // Any other 400 stays what it was.
        assertInstanceOf(GeminiException.Unknown::class.java, OpenAiErrors.mapHttpError(400, """{"error":{"message":"bad"}}""", null))
    }

    // --- history shared with other services ---

    @Test
    fun `provider items survive the saved history and never reach Gemini`() {
        val item = obj("""{"type":"reasoning","id":"rs_1","encrypted_content":"abc"}""")
        val content = GeminiContent(
            role = "model",
            parts = listOf(
                GeminiPart(thought = true, providerItem = ProviderItem("gpt-test", item)),
                GeminiPart(text = "hello"),
            ),
        )

        val restored = Json.decodeFromString(GeminiContent.serializer(), Json.encodeToString(GeminiContent.serializer(), content))
        assertEquals(content, restored)

        val forGemini = GenerateContentRequest(contents = listOf(content)).withoutProviderItems()
        assertEquals(listOf("hello"), forGemini.contents.single().parts.map { it.text })

        // A turn that was nothing but such an item leaves no empty content behind: Gemini rejects those.
        val onlyItem = GenerateContentRequest(contents = listOf(content.copy(parts = content.parts.take(1))))
        assertTrue(onlyItem.withoutProviderItems().contents.isEmpty())

        val untouched = GenerateContentRequest(contents = hi.contents)
        assertSame(untouched, untouched.withoutProviderItems())
    }

    @Test
    fun `an old saved history without the new field still loads`() {
        val old = """{"role":"model","parts":[{"text":"hello","thoughtSignature":"s"}]}"""

        val content = Json.decodeFromString(GeminiContent.serializer(), old)

        assertNull(content.parts.single().providerItem)
    }
}
