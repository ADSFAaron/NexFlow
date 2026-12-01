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
package com.nexflow.core.flowschema

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

object FlowSerializer {
    const val CURRENT_SCHEMA_VERSION = 1

    private const val MAX_JSON_BYTES = 2 * 1024 * 1024

    fun decode(json: String): Result<FlowJson> = runCatching {
        require(json.length <= MAX_JSON_BYTES && json.toByteArray(Charsets.UTF_8).size <= MAX_JSON_BYTES) {
            "Flow JSON exceeds 2 MiB"
        }
        val root = Json.parseToJsonElement(json) as? JsonObject
            ?: throw IllegalArgumentException("Expected a Flow JSON object")
        val version = root["schema_version"] as? JsonPrimitive
        require(version != null && !version.isString && version.intOrNull != null) {
            "/schema_version: expected an integer"
        }
        require(version.intOrNull == CURRENT_SCHEMA_VERSION) {
            "/schema_version: unsupported version ${version.content}, expected $CURRENT_SCHEMA_VERSION"
        }
        Json.decodeFromJsonElement<FlowJson>(root)
    }

    fun encode(flow: FlowJson): String = Json.encodeToString(FlowJson.serializer(), flow)
}
