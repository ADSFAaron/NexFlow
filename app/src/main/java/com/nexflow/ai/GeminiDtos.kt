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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * Wire types for the Gemini REST API (v1beta `models.generateContent` / `models.list`).
 * Field names match the API's camelCase JSON exactly.
 */

@Serializable
data class GenerateContentRequest(
    val contents: List<GeminiContent>,
    val systemInstruction: GeminiContent? = null,
    val tools: List<GeminiTool>? = null,
    val toolConfig: GeminiToolConfig? = null,
)

@Serializable
data class GeminiContent(
    val role: String? = null,
    val parts: List<GeminiPart>,
)

@Serializable
data class GeminiPart(
    val text: String? = null,
    val functionCall: GeminiFunctionCall? = null,
    val functionResponse: GeminiFunctionResponse? = null,
    /** True when this part is model reasoning (thought summary), not user-facing output. */
    val thought: Boolean? = null,
    /**
     * Opaque reasoning signature. Gemini 3 REJECTS (HTTP 400) any history whose functionCall
     * parts are missing it, so it must survive the response→history→request round trip.
     */
    val thoughtSignature: String? = null,
    /** An image the user attached. See [AiChatOrchestrator] for how it gets here from disk. */
    val inlineData: GeminiBlob? = null,
    /**
     * Something another service needs back to carry on its own reasoning (OpenAI's encrypted
     * reasoning item). Opaque to everyone else: it is never sent to Gemini, and a service that
     * did not write it ignores it. See [ProviderItem].
     */
    val providerItem: ProviderItem? = null,
)

/**
 * An output item a service wants replayed verbatim on the next request. Kept with the model that
 * wrote it, because such items are only meaningful to that model: switching models mid-conversation
 * (which the chat lets you do) must not replay another model's reasoning.
 */
@Serializable
data class ProviderItem(
    val model: String,
    val item: JsonObject,
)

/**
 * A function call made by another service carries no Gemini `thoughtSignature`, and Gemini 3
 * rejects any call without one. This is Google's documented value for calls it didn't issue.
 */
internal const val FOREIGN_CALL_SIGNATURE = "skip_thought_signature_validator"

/** The request as Gemini should see it: parts that belong to another service are left out. */
internal fun GenerateContentRequest.withoutProviderItems(): GenerateContentRequest {
    if (contents.none { c -> c.parts.any { it.providerItem != null } }) return this
    return copy(
        contents = contents.mapNotNull { content ->
            val kept = content.parts.filter { it.providerItem == null }
            if (kept.isEmpty()) null else content.copy(parts = kept)
        },
    )
}

@Serializable
data class GeminiBlob(
    val mimeType: String,
    /** Base64 bytes on the wire; in the conversation history, a reference to a local file. */
    val data: String,
)

@Serializable
data class GeminiFunctionCall(
    val name: String,
    val args: JsonObject = JsonObject(emptyMap()),
)

@Serializable
data class GeminiFunctionResponse(
    val name: String,
    val response: JsonObject,
)

@Serializable
data class GeminiTool(
    val functionDeclarations: List<GeminiFunctionDeclaration>,
)

@Serializable
data class GeminiFunctionDeclaration(
    val name: String,
    val description: String,
    val parameters: JsonObject? = null,
)

@Serializable
data class GeminiToolConfig(
    val functionCallingConfig: GeminiFunctionCallingConfig,
)

@Serializable
data class GeminiFunctionCallingConfig(
    val mode: String,
    val allowedFunctionNames: List<String>? = null,
)

@Serializable
data class GenerateContentResponse(
    val candidates: List<GeminiCandidate> = emptyList(),
    val promptFeedback: GeminiPromptFeedback? = null,
    val usageMetadata: GeminiUsageMetadata? = null,
) {
    /** Parts of the first candidate, or empty when the prompt was blocked. */
    val parts: List<GeminiPart>
        get() = candidates.firstOrNull()?.content?.parts.orEmpty()
}

/**
 * Token accounting for one request. The user pays for their own API key, so the app has no
 * business hiding what a conversation costs.
 */
@Serializable
data class GeminiUsageMetadata(
    /** The whole prompt, including whatever part of it was served from cache. */
    val promptTokenCount: Int = 0,
    /** How much of [promptTokenCount] came from cache. */
    val cachedContentTokenCount: Int = 0,
    val candidatesTokenCount: Int = 0,
    val toolUsePromptTokenCount: Int = 0,
    /** Thinking is billed as output, though the user never sees it. */
    val thoughtsTokenCount: Int = 0,
    /** Prompt + tool-use prompt + thoughts + candidates, per the API reference. */
    val totalTokenCount: Int = 0,
    /** [promptTokenCount] split by modality, which is how images show up as their own cost. */
    val promptTokensDetails: List<GeminiModalityTokenCount> = emptyList(),
)

@Serializable
data class GeminiModalityTokenCount(
    val modality: String? = null,
    val tokenCount: Int = 0,
)

@Serializable
data class GeminiCandidate(
    val content: GeminiContent? = null,
    val finishReason: String? = null,
)

@Serializable
data class GeminiPromptFeedback(
    val blockReason: String? = null,
)

@Serializable
data class GeminiErrorBody(
    val error: GeminiErrorDetail? = null,
)

@Serializable
data class GeminiErrorDetail(
    val code: Int? = null,
    val message: String? = null,
    val status: String? = null,
    /** google.rpc.ErrorInfo entries; `reason` distinguishes e.g. API_KEY_INVALID from other 400s. */
    val details: List<JsonObject> = emptyList(),
)

@Serializable
data class ListModelsResponse(
    val models: List<GeminiModelInfo> = emptyList(),
    val nextPageToken: String? = null,
)

@Serializable
data class GeminiModelInfo(
    /** Resource name, e.g. "models/gemini-3.5-flash". */
    val name: String,
    val displayName: String? = null,
    val description: String? = null,
    val supportedGenerationMethods: List<String> = emptyList(),
) {
    /** Bare model id usable in the generateContent path, e.g. "gemini-3.5-flash". */
    val modelId: String get() = name.removePrefix("models/")
}
