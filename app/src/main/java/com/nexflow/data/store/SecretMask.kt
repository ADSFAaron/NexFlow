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
package com.nexflow.data.store

import com.nexflow.core.flowschema.FlowJson
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Keeps the secret values a store flow was installed with (tokens, keys; docs/flow-store/DESIGN.md
 * "機密值") out of every place that leaves the flow's own storage: a file export, the text sent to
 * an AI, and the execution log.
 *
 * It works on the value, not on where the value sits, because a secret ends up in places the
 * installer never wrote: a header line built from it, a URL, the error an HTTP failure prints.
 * Matching is by substring, so a value shorter than [MIN_LENGTH] is not masked: a two-letter "secret"
 * would blank half of every message. The setup form asks for tokens, which are longer.
 *
 * Three ways out, one per audience:
 * - [blank]: the recipient of an export fills it in themselves, so it becomes empty;
 * - [hide] / [restore]: the AI sees `⟦secret:<id>⟧` and can echo it back, and [restore] puts the
 *   real value back when the user keeps the AI's revision, so the model never has the value and
 *   cannot overwrite it;
 * - [log]: a log line shows [LOG_MASK].
 */
class SecretMask(private val secrets: Map<String, String>) {
    private val entries: List<Pair<String, String>> = secrets
        .mapValues { it.value.trim() }
        .filterValues { it.length >= MIN_LENGTH }
        .toList()
        .sortedByDescending { it.second.length } // so a value that contains another is replaced whole

    val isEmpty: Boolean get() = entries.isEmpty()

    /** Both masks' secrets; on the same id, [other] wins. */
    operator fun plus(other: SecretMask): SecretMask = SecretMask(secrets + other.secrets)

    fun blank(text: String): String = replaceAll(text) { _, _ -> "" }
    fun log(text: String): String = replaceAll(text) { _, _ -> LOG_MASK }
    fun hide(text: String): String = replaceAll(text) { id, _ -> placeholder(id) }

    fun restore(text: String): String {
        var out = text
        for ((id, value) in entries) out = out.replace(placeholder(id), value)
        return out
    }

    fun blank(json: JsonElement): JsonElement = mapStrings(json, ::blank)
    fun hide(json: JsonElement): JsonElement = mapStrings(json, ::hide)
    fun restore(json: JsonElement): JsonElement = mapStrings(json, ::restore)

    fun blank(flow: FlowJson): FlowJson = viaTree(flow) { blank(it) }
    fun hide(flow: FlowJson): FlowJson = viaTree(flow) { hide(it) }
    fun restore(flow: FlowJson): FlowJson = viaTree(flow) { restore(it) }

    private fun viaTree(flow: FlowJson, f: (JsonElement) -> JsonElement): FlowJson {
        if (entries.isEmpty()) return flow
        val tree = Json.encodeToJsonElement(FlowJson.serializer(), flow)
        return Json.decodeFromJsonElement(FlowJson.serializer(), f(tree))
    }

    /**
     * Replaces each secret in both spellings: as typed, and as JSON writes it (a quote or backslash
     * escaped), because the AI is shown configs as encoded JSON.
     */
    private fun replaceAll(text: String, replacement: (id: String, value: String) -> String): String {
        if (entries.isEmpty()) return text
        var out = text
        for ((id, value) in entries) {
            val with = replacement(id, value)
            out = out.replace(value, with)
            val escaped = jsonEscaped(value)
            if (escaped != value) out = out.replace(escaped, with)
        }
        return out
    }

    private fun mapStrings(json: JsonElement, f: (String) -> String): JsonElement = when (json) {
        is JsonPrimitive -> if (json.isString) JsonPrimitive(f(json.content)) else json
        is JsonObject -> JsonObject(json.mapValues { mapStrings(it.value, f) })
        is JsonArray -> JsonArray(json.map { mapStrings(it, f) })
    }

    companion object {
        const val MIN_LENGTH = 4
        const val LOG_MASK = "••••••"
        val NONE = SecretMask(emptyMap())

        fun placeholder(id: String) = "⟦secret:$id⟧"

        private fun jsonEscaped(value: String): String =
            Json.encodeToString(String.serializer(), value).removeSurrounding("\"")
    }
}
