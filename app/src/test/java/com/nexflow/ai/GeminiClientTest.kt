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
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GeminiClientTest {

    private val client = GeminiClient(mockk<HttpClient>())

    @Test
    fun `what another service wrote into the history is not sent to Gemini`() = runTest {
        var sent = ""
        val gemini = GeminiClient(
            HttpClient(
                MockEngine { request ->
                    sent = (request.body as TextContent).text
                    respond("data: {}\n\n", io.ktor.http.HttpStatusCode.OK, headersOf())
                },
            ) { install(HttpTimeout) },
        )
        val history = GenerateContentRequest(
            contents = listOf(
                GeminiContent(role = "user", parts = listOf(GeminiPart(text = "hi"))),
                GeminiContent(
                    role = "model",
                    parts = listOf(
                        GeminiPart(thought = true, providerItem = ProviderItem("gpt-test", buildJsonObject {})),
                        GeminiPart(text = "hello"),
                    ),
                ),
            ),
        )

        gemini.streamGenerateContent("key", "gemini-test", history).toList()

        assertTrue("hello" in sent)
        assertFalse("providerItem" in sent, sent)
    }

    // --- HTTP error mapping -------------------------------------------------

    @Test
    fun `400 with API_KEY_INVALID reason maps to InvalidKey`() {
        val body = """
            {"error": {"code": 400, "message": "API key not valid. Please pass a valid API key.",
             "status": "INVALID_ARGUMENT",
             "details": [{"@type": "type.googleapis.com/google.rpc.ErrorInfo",
                          "reason": "API_KEY_INVALID", "domain": "googleapis.com"}]}}
        """.trimIndent()
        assertInstanceOf(GeminiException.InvalidKey::class.java, client.mapHttpError(400, body))
    }

    @Test
    fun `400 from a malformed request is NOT blamed on the key`() {
        val body = """
            {"error": {"code": 400,
             "message": "Function calling is not enabled for this model.",
             "status": "INVALID_ARGUMENT"}}
        """.trimIndent()
        val mapped = client.mapHttpError(400, body)
        assertInstanceOf(GeminiException.Unknown::class.java, mapped)
        // The API's own message must survive so the user sees the real cause
        assertEquals("Function calling is not enabled for this model.", mapped.message)
    }

    @Test
    fun `401 and 403 map to InvalidKey`() {
        val body = """{"error": {"code": 403, "message": "Permission denied", "status": "PERMISSION_DENIED"}}"""
        assertInstanceOf(GeminiException.InvalidKey::class.java, client.mapHttpError(401, body))
        assertInstanceOf(GeminiException.InvalidKey::class.java, client.mapHttpError(403, body))
    }

    @Test
    fun `404 and 429 keep their specific types`() {
        assertInstanceOf(
            GeminiException.ModelNotFound::class.java,
            client.mapHttpError(404, """{"error": {"message": "model not found"}}"""),
        )
        assertInstanceOf(
            GeminiException.RateLimited::class.java,
            client.mapHttpError(429, """{"error": {"message": "quota exceeded"}}"""),
        )
    }

    @Test
    fun `429 on a per-minute quota carries Google's retry delay`() {
        val body = """
            {"error": {"code": 429, "message": "You exceeded your current quota.", "status": "RESOURCE_EXHAUSTED",
             "details": [
               {"@type": "type.googleapis.com/google.rpc.QuotaFailure",
                "violations": [{"quotaMetric": "generativelanguage.googleapis.com/generate_content_free_tier_requests",
                                "quotaId": "GenerateRequestsPerMinutePerProjectPerModel-FreeTier",
                                "quotaDimensions": {"location": "global", "model": "gemini-3.5-flash"},
                                "quotaValue": "10"}]},
               {"@type": "type.googleapis.com/google.rpc.Help", "links": []},
               {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "37.5s"}]}}
        """.trimIndent()
        val mapped = client.mapHttpError(429, body) as GeminiException.RateLimited
        assertEquals(37_500L, mapped.retryAfterMillis)
        assertEquals(false, mapped.daily)
        assertEquals(false, mapped.noQuota)
    }

    @Test
    fun `429 on a daily quota is told apart even when RetryInfo says seconds`() {
        val body = """
            {"error": {"code": 429, "message": "quota", "details": [
               {"@type": "type.googleapis.com/google.rpc.QuotaFailure",
                "violations": [{"quotaId": "GenerateRequestsPerDayPerProjectPerModel-FreeTier", "quotaValue": "250"}]},
               {"@type": "type.googleapis.com/google.rpc.RetryInfo", "retryDelay": "1s"}]}}
        """.trimIndent()
        assertEquals(true, (client.mapHttpError(429, body) as GeminiException.RateLimited).daily)
    }

    @Test
    fun `429 with a quota of zero means the model is not in the plan`() {
        val body = """
            {"error": {"code": 429, "message": "limit: 0", "details": [
               {"@type": "type.googleapis.com/google.rpc.QuotaFailure",
                "violations": [{"quotaId": "GenerateRequestsPerMinutePerProjectPerModel-FreeTier", "quotaValue": "0"}]}]}}
        """.trimIndent()
        assertEquals(true, (client.mapHttpError(429, body) as GeminiException.RateLimited).noQuota)
    }

    @Test
    fun `unparseable error body falls back to the status code`() {
        val mapped = client.mapHttpError(500, "<html>Internal error</html>")
        assertInstanceOf(GeminiException.Unavailable::class.java, mapped)
        assertEquals("HTTP 500", mapped.message)
    }

    @Test
    fun `503 high demand maps to Unavailable so it gets retried`() {
        val body = """
            {"error": {"code": 503,
             "message": "This model is currently experiencing high demand. Spikes in demand are usually temporary. Please try again later.",
             "status": "UNAVAILABLE"}}
        """.trimIndent()
        assertInstanceOf(GeminiException.Unavailable::class.java, client.mapHttpError(503, body))
        assertInstanceOf(GeminiException.Unavailable::class.java, client.mapHttpError(502, "bad gateway"))
    }

    @Test
    fun `504 is not treated as a busy server`() {
        // A deadline overrun repeats itself on retry; only the status code's own class applies.
        assertInstanceOf(GeminiException.Unknown::class.java, client.mapHttpError(504, "{}"))
    }

    // --- Model picker filtering ---------------------------------------------

    private fun model(
        id: String,
        methods: List<String> = listOf("generateContent"),
        description: String? = null,
        displayName: String? = null,
    ) = GeminiModelInfo(
        name = "models/$id",
        displayName = displayName,
        description = description,
        supportedGenerationMethods = methods,
    )

    @Test
    fun `chatModels keeps only current text-chat gemini models, newest first`() {
        val filtered = GeminiClient.chatModels(
            listOf(
                model("gemini-2.5-pro"),
                model("gemini-3.5-flash"),
                model("gemini-2.5-flash"),
            ),
        )
        assertEquals(
            listOf("gemini-3.5-flash", "gemini-2.5-pro", "gemini-2.5-flash"),
            filtered.map { it.modelId },
        )
    }

    @Test
    fun `special-purpose variants are excluded even when they support generateContent`() {
        val filtered = GeminiClient.chatModels(
            listOf(
                model("gemini-3.5-flash"),
                model("gemini-2.5-flash-image"),
                model("gemini-2.5-flash-preview-tts"),
                model("gemini-2.5-flash-native-audio-dialog"),
                model("gemini-live-2.5-flash-preview"),
                model("gemini-embedding-001"),
            ),
        )
        assertEquals(listOf("gemini-3.5-flash"), filtered.map { it.modelId })
    }

    @Test
    fun `retired families and self-described deprecated models are excluded`() {
        val filtered = GeminiClient.chatModels(
            listOf(
                model("gemini-3.5-flash"),
                model("gemini-1.5-flash"),
                model("gemini-2.0-flash"),
                model("gemini-2.5-flash-old", description = "Deprecated on June 1, 2026."),
                model("gemini-2.5-pro-old", displayName = "Gemini 2.5 Pro (Deprecated)"),
            ),
        )
        assertEquals(listOf("gemini-3.5-flash"), filtered.map { it.modelId })
    }

    @Test
    fun `non-gemini and non-generateContent models are excluded`() {
        val filtered = GeminiClient.chatModels(
            listOf(
                model("gemini-3.5-flash"),
                model("gemma-3-27b-it"),
                model("imagen-4.0-generate-001", methods = listOf("predict")),
                model("veo-3.0-generate-preview", methods = listOf("predictLongRunning")),
                model("aqa"),
                model("gemini-3.1-pro-preview", methods = listOf("countTokens")),
            ),
        )
        assertEquals(listOf("gemini-3.5-flash"), filtered.map { it.modelId })
        assertTrue(filtered.none { "gemma" in it.modelId })
    }

    // --- SSE stream parsing --------------------------------------------------

    @Test
    fun `a data line becomes one chunk`() {
        val line = """data: {"candidates":[{"content":{"role":"model","parts":[{"text":"Hi"}]}}]}"""
        assertEquals("Hi", client.parseSseLine(line)?.parts?.single()?.text)
    }

    @Test
    fun `blank lines, comments and keep-alives are not chunks`() {
        // Event separators and comment lines are part of the SSE format, not model output
        assertNull(client.parseSseLine(""))
        assertNull(client.parseSseLine(": keep-alive"))
        assertNull(client.parseSseLine("event: message"))
        assertNull(client.parseSseLine("data: "))
    }

    @Test
    fun `an unreadable payload is skipped instead of killing the stream`() {
        // Half an answer already streamed; a garbage line must not throw it away
        assertNull(client.parseSseLine("data: [DONE]"))
        assertNull(client.parseSseLine("""data: {"candidates":"""))
    }

    @Test
    fun `usage metadata rides along on the chunk that carries it`() {
        val line = """data: {"candidates":[],"usageMetadata":{"totalTokenCount":1234}}"""
        assertEquals(1234, client.parseSseLine(line)?.usageMetadata?.totalTokenCount)
    }

    @Test
    fun `usage metadata keeps the thinking, cache and per-modality counts`() {
        val line = """data: {"candidates":[],"usageMetadata":{"promptTokenCount":5000,""" +
            """"cachedContentTokenCount":4096,"candidatesTokenCount":80,"thoughtsTokenCount":320,""" +
            """"totalTokenCount":5400,"promptTokensDetails":[{"modality":"TEXT","tokenCount":3800},""" +
            """{"modality":"IMAGE","tokenCount":1200}]}}"""

        val usage = client.parseSseLine(line)?.usageMetadata

        assertEquals(4096, usage?.cachedContentTokenCount)
        assertEquals(320, usage?.thoughtsTokenCount)
        assertEquals(listOf("TEXT", "IMAGE"), usage?.promptTokensDetails?.map { it.modality })
    }
}
