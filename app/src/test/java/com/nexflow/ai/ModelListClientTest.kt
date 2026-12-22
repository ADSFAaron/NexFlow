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
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ModelListClientTest {

    private var lastRequest: HttpRequestData? = null

    private fun client(body: String, status: HttpStatusCode = HttpStatusCode.OK) = ModelListClient(
        HttpClient(
            MockEngine { request ->
                lastRequest = request
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            },
        ),
    )

    private fun ids(models: List<ModelOption>) = models.map { it.id }

    private val openAiList = """{"object":"list","data":[
        {"id":"text-embedding-3-small","object":"model","created":10,"owned_by":"openai"},
        {"id":"gpt-old","object":"model","created":100,"owned_by":"openai"},
        {"id":"whisper-1","object":"model","created":20,"owned_by":"openai-internal"},
        {"id":"gpt-new","object":"model","created":300,"owned_by":"openai"},
        {"id":"gpt-image-1","object":"model","created":250,"owned_by":"system"},
        {"id":"tts-1","object":"model","created":30,"owned_by":"openai"},
        {"id":"gpt-4o-realtime-preview","object":"model","created":260,"owned_by":"system"},
        {"id":"gpt-live-1.2","object":"model","created":400,"owned_by":"system"},
        {"id":"o-mini","object":"model","created":200,"owned_by":"openai"}]}"""

    @Test
    fun `OpenAI's list keeps the models that can chat, newest first`() = runTest {
        val models = client(openAiList)
            .list(AiProvider.OPENAI, CustomEndpoint("https://api.openai.com/v1", "sk", "")).getOrThrow()

        assertEquals(listOf("gpt-new", "o-mini", "gpt-old"), ids(models))
    }

    @Test
    fun `the list is asked for with the key, at the service's own address`() = runTest {
        client(openAiList).list(AiProvider.OPENAI, CustomEndpoint("https://api.openai.com/v1", "sk-x", ""))

        val request = lastRequest!!
        assertEquals("https://api.openai.com/v1/models", request.url.toString())
        assertEquals("Bearer sk-x", request.headers[HttpHeaders.Authorization])
    }

    @Test
    fun `OpenRouter is asked only for models that take tools, and keeps its own order and names`() = runTest {
        val body = """{"data":[{"id":"vendor/b","name":"Vendor: B"},{"id":"vendor/a","name":"Vendor: A"}]}"""

        val models = client(body)
            .list(AiProvider.OPENROUTER, CustomEndpoint("https://openrouter.ai/api/v1", "sk", "")).getOrThrow()

        assertEquals("tools", lastRequest!!.url.parameters["supported_parameters"])
        assertEquals(listOf("vendor/b", "vendor/a"), ids(models))
        assertEquals("Vendor: B", models.first().name)
    }

    private val claudeList = """{"data":[
        {"type":"model","id":"claude-new","display_name":"Claude New","created_at":"2026-09-21T00:00:00Z"},
        {"type":"model","id":"claude-old","display_name":"claude-old","created_at":"not a date"}],
        "has_more":false,"first_id":"claude-new","last_id":"claude-old"}"""

    @Test
    fun `Claude's list is asked for with its own headers, in one page, and keeps the service's order`() = runTest {
        val models = client(claudeList)
            .list(AiProvider.ANTHROPIC, CustomEndpoint("https://api.anthropic.com/v1", "sk-ant", "")).getOrThrow()

        val request = lastRequest!!
        assertEquals("https://api.anthropic.com/v1/models?limit=1000", request.url.toString())
        assertEquals("Bearer sk-ant", request.headers[HttpHeaders.Authorization])
        assertEquals("2026-10-21", request.headers["anthropic-version"])
        assertEquals(listOf("claude-new", "claude-old"), ids(models))
        assertEquals("Claude New", models[0].name)
        assertEquals(1_789_948_800L, models[0].created)
        assertNull(models[1].name, "a name equal to the id is not repeated")
        assertNull(models[1].created, "an unreadable date is no date")
    }

    @Test
    fun `Claude's errors are read in Anthropic's shape`() = runTest {
        val result = client(
            """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""",
            HttpStatusCode.Unauthorized,
        ).list(AiProvider.ANTHROPIC, CustomEndpoint("https://api.anthropic.com/v1", "bad", ""))

        val error = result.exceptionOrNull()
        assertInstanceOf(GeminiException.InvalidKey::class.java, error)
        assertEquals("invalid x-api-key", error!!.message)
    }

    @Test
    fun `another service's list is sorted by name and its key is optional`() = runTest {
        val models = client("""{"data":[{"id":"qwen3"},{"id":"llama3"}]}""")
            .list(AiProvider.CUSTOM, CustomEndpoint("http://localhost:11434/v1", null, "")).getOrThrow()

        assertEquals(listOf("llama3", "qwen3"), ids(models))
        assertNull(lastRequest!!.headers[HttpHeaders.Authorization])
        assertNull(lastRequest!!.url.parameters["supported_parameters"])
    }

    @Test
    fun `a rejected key is reported as one`() = runTest {
        val result = client("""{"error":{"message":"Incorrect API key provided"}}""", HttpStatusCode.Unauthorized)
            .list(AiProvider.OPENAI, CustomEndpoint("https://api.openai.com/v1", "bad", ""))

        val error = result.exceptionOrNull()
        assertInstanceOf(GeminiException.InvalidKey::class.java, error)
        assertEquals("Incorrect API key provided", error!!.message)
    }

    @Test
    fun `entries without an id are dropped and a name equal to the id is not repeated`() {
        val parsed = client("").parse("""{"data":[{"id":""},{"id":"m","name":"m"},{"id":"n","name":"Nice"}]}""")

        assertEquals(listOf("m", "n"), ids(parsed))
        assertNull(parsed[0].name)
        assertEquals("Nice", parsed[1].name)
    }

    @Test
    fun `searching matches the id or the name, ignoring case`() {
        val models = listOf(ModelOption("vendor/alpha", "Big Model"), ModelOption("vendor/beta"), ModelOption("gpt-x"))

        assertEquals(listOf("vendor/alpha", "vendor/beta"), ids(ModelFilters.search(models, " VENDOR ")))
        assertEquals(listOf("vendor/alpha"), ids(ModelFilters.search(models, "big")))
        assertEquals(models, ModelFilters.search(models, "  "))
        assertTrue(ModelFilters.search(models, "nothing like it").isEmpty())
    }
}
