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
package com.nexflow.core.macrodroid.parser

import com.nexflow.core.macrodroid.model.MdrParseIssue
import com.nexflow.core.macrodroid.model.MdrMacro
import com.nexflow.core.macrodroid.model.MdrRoot
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

private val mdrJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    isLenient = true
}

object MdrParser {

    fun parse(content: String): Result<MdrRoot> = runCatching {
        val root = mdrJson.parseToJsonElement(content) as? JsonObject
            ?: throw IllegalArgumentException("Expected a MacroDroid JSON object")
        require("schema_version" !in root) { "Expected a MacroDroid export" }
        val backup = root["macroList"]
        require(backup == null || backup is JsonArray) { "macroList must be an array" }
        val entries = backup.orEmpty().ifEmpty { listOfNotNull(root["macro"]) }
        val rejected = mutableListOf<MdrParseIssue>()
        val macros = entries.mapIndexedNotNull { index, entry ->
            try {
                mdrJson.decodeFromJsonElement<MdrMacro>(entry)
            } catch (e: IllegalArgumentException) {
                val name = ((entry as? JsonObject)?.get("m_name") as? JsonPrimitive)?.contentOrNull
                rejected += MdrParseIssue(name ?: "macroList[$index]", e.message.orEmpty())
                null
            }
        }
        if (backup.isNullOrEmpty() && root["macro"] != null) {
            MdrRoot(singleMacro = macros.singleOrNull(), rejected = rejected)
        } else {
            MdrRoot(macroList = macros, rejected = rejected)
        }
    }

    /**
     * Whether this looks like a MacroDroid export rather than a NexFlow flow.
     *
     * Both formats are JSON objects, so "starts with a brace" tells them apart from nothing —
     * a MacroDroid file routed to the .flow reader just fails to parse. These two keys are
     * MacroDroid's own and appear in every export: the backup wrapper and the single-macro
     * wrapper respectively.
     */
    fun looksLikeMacroDroid(content: String): Boolean {
        val root = runCatching { mdrJson.parseToJsonElement(content) }.getOrNull() as? JsonObject ?: return false
        return "schema_version" !in root && (root["macroList"] is JsonArray || root["macro"] is JsonObject)
    }
}
