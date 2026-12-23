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

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.JsonElement

/** Validates the fields actually present. Device permissions and installed packages are checked separately. */
fun FlowCatalog.StepEntry.validateConfig(
    type: String,
    config: JsonObject,
    prefix: String,
    allowBlank: Boolean = false,
    strictTypes: Boolean = false,
): List<ValidationError> = buildList {
    for ((key, value) in config) {
        val field = keys[key]
        if (field == null) {
            val allowed = if (keys.isEmpty()) "$type takes no config." else "Allowed: ${keys.keys.joinToString(",")}"
            add(ValidationError("$prefix.config", "unknown key \"$key\" for $type. $allowed"))
            continue
        }

        val path = "$prefix.config.$key"
        val primitive = value as? JsonPrimitive
        // An unfilled field has nothing to check, and one filled from a variable is only known
        // when the flow runs: neither its type nor its range can be judged here.
        if (allowBlank && primitive?.content?.isBlank() == true) continue
        if (strictTypes && primitive?.isString == true && "{{" in primitive.content) continue
        if (strictTypes && !field.valueType.matches(value)) {
            add(ValidationError(path, "expected ${field.valueType.name.lowercase()}"))
            continue
        }
        if (field.valueType == FlowCatalog.ValueType.STRING_ARRAY && value !is JsonPrimitive &&
            (value !is JsonArray || value.any { it !is JsonPrimitive || !it.isString })
        ) {
            add(ValidationError("$prefix.config.$key", "expected an array of strings"))
            continue
        }
        val text = (value as? JsonPrimitive)?.content ?: value.toString()
        if (allowBlank && text.isBlank()) continue
        val values = field.values
        if (values != null && text !in values) {
            add(ValidationError(path, "invalid value \"$text\". Allowed: ${values.joinToString(",")}"))
        }
        val bounds = field.unitRanges?.let { ranges ->
            val unitKey = keys.entries.firstOrNull { it.value.input == "Unit" }?.key
            val unit = unitKey?.let { (config[it] as? JsonPrimitive)?.content } ?: ranges.keys.firstOrNull()
            ranges[unit]
        }
        val min = bounds?.firstOrNull() ?: field.min
        val max = bounds?.lastOrNull() ?: field.max
        if (min != null && max != null && text.toIntOrNull()?.let { it in min..max } != true) {
            add(ValidationError(path, "must be an integer in $min..$max"))
        }
    }
}

private fun FlowCatalog.ValueType.matches(value: JsonElement): Boolean {
    val primitive = value as? JsonPrimitive
    return when (this) {
        FlowCatalog.ValueType.STRING -> primitive?.isString == true
        FlowCatalog.ValueType.INTEGER -> primitive != null && !primitive.isString && primitive.intOrNull != null
        FlowCatalog.ValueType.BOOLEAN -> primitive != null && !primitive.isString && primitive.booleanOrNull != null
        FlowCatalog.ValueType.STRING_ARRAY -> value is JsonArray && value.all { it is JsonPrimitive && it.isString }
    }
}
