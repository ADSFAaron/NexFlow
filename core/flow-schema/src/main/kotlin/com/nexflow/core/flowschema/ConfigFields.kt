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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

fun JsonElement.fieldText(field: FlowCatalog.KeyEntry?): String = when {
    this is JsonPrimitive -> content
    this is JsonArray && field?.input == "DayPicker" -> joinToString(",") { if (it is JsonPrimitive) it.content else it.toString() }
    else -> toString()
}

/** Editor controls supply text. Encode each edited value according to its catalog definition. */
fun encodeTextConfig(
    fields: Map<String, String>,
    definition: FlowCatalog.StepEntry?,
    previous: JsonObject? = null,
): JsonObject = JsonObject(fields.mapValues { (key, text) ->
    val field = definition?.keys?.get(key)
    val original = previous?.get(key)
    if (original != null && text == original.fieldText(field)) return@mapValues original
    when (field?.valueType) {
        FlowCatalog.ValueType.INTEGER -> text.toIntOrNull()?.let(::JsonPrimitive)
        FlowCatalog.ValueType.BOOLEAN -> text.toBooleanStrictOrNull()?.let(::JsonPrimitive)
        FlowCatalog.ValueType.STRING_ARRAY -> if (field.input == "DayPicker") {
            JsonArray(text.split(',').filter(String::isNotBlank).map(::JsonPrimitive))
        } else {
            runCatching { Json.parseToJsonElement(text) }.getOrNull()?.let { list ->
                list.takeIf { it is JsonArray && it.all { item -> item is JsonPrimitive && item.isString } }
            }
        }
        else -> null
    } ?: JsonPrimitive(text)
})

/**
 * [config] with each value in the JSON type its field declares, as flow v2 requires. A value that
 * cannot be read as that type, blank and `{{variable}}` included, stays the text it was.
 */
fun typedConfig(config: JsonObject, definition: FlowCatalog.StepEntry?): JsonObject =
    JsonObject(config.mapValues { (key, value) ->
        val field = definition?.keys?.get(key)
        if (field == null || value !is JsonPrimitive || value is JsonNull) return@mapValues value
        when {
            field.valueType == FlowCatalog.ValueType.STRING -> JsonPrimitive(value.content)
            value.isString -> encodeTextConfig(mapOf(key to value.content), definition).getValue(key)
            else -> value
        }
    })
