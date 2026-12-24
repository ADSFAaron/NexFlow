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

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Kotlinx JSON accepts quoted booleans and numbers for typed DTO properties. The Flow format
 * keeps those tokens distinct from strings. Config JSON is validated by the action contract.
 */
@OptIn(ExperimentalSerializationApi::class)
internal fun requireFlowJsonTypes(
    value: JsonElement,
    descriptor: SerialDescriptor,
    path: String = "",
    depth: Int = 0,
) {
    require(depth <= MAX_FLOW_JSON_DEPTH) { "$path: excessive nesting" }
    if (value == JsonNull) {
        require(descriptor.isNullable || descriptor.serialName == "kotlinx.serialization.json.JsonElement") {
            "$path: unexpected null"
        }
        return
    }

    val primitive = value as? JsonPrimitive
    when (descriptor.kind) {
        PrimitiveKind.STRING, SerialKind.ENUM ->
            require(primitive?.isString == true) { "$path: expected a string" }
        PrimitiveKind.BOOLEAN ->
            require(primitive != null && !primitive.isString && primitive.booleanOrNull != null) {
                "$path: expected a boolean"
            }
        PrimitiveKind.INT ->
            require(primitive != null && !primitive.isString && primitive.intOrNull != null) {
                "$path: expected an integer"
            }
        PrimitiveKind.LONG ->
            require(primitive != null && !primitive.isString && primitive.longOrNull != null) {
                "$path: expected an integer"
            }
        PrimitiveKind.DOUBLE ->
            require(primitive != null && !primitive.isString && primitive.doubleOrNull?.isFinite() == true) {
                "$path: expected a finite number"
            }
        StructureKind.LIST -> {
            require(value is JsonArray) { "$path: expected an array" }
            value.forEachIndexed { index, child ->
                requireFlowJsonTypes(child, descriptor.getElementDescriptor(0), "$path/$index", depth + 1)
            }
        }
        StructureKind.CLASS, StructureKind.OBJECT -> {
            require(value is JsonObject) { "$path: expected an object" }
            requireObjectFields(value, descriptor, path, depth)
        }
        PolymorphicKind.SEALED -> {
            if (descriptor.serialName == "kotlinx.serialization.json.JsonElement") return
            require(value is JsonObject) { "$path: expected an object" }
            val kind = value["kind"] as? JsonPrimitive
            require(kind?.isString == true) { "$path/kind: expected a discriminator" }
            val variants = descriptor.getElementDescriptor(1)
            val variantIndex = variants.getElementIndex(kind.content)
            require(variantIndex >= 0) { "$path/kind: unknown discriminator" }
            requireObjectFields(value, variants.getElementDescriptor(variantIndex), path, depth, discriminator = "kind")
        }
        // JsonObject config maps preserve raw tokens for action validation.
        StructureKind.MAP -> require(value is JsonObject) { "$path: expected an object" }
        else -> error("Unsupported Flow type: ${descriptor.serialName}")
    }
}

@OptIn(ExperimentalSerializationApi::class)
private fun requireObjectFields(
    value: JsonObject,
    descriptor: SerialDescriptor,
    path: String,
    depth: Int,
    discriminator: String? = null,
) {
    for ((key, child) in value) {
        if (key == discriminator) continue
        val index = descriptor.getElementIndex(key)
        require(index >= 0) { "$path/$key: unknown field" }
        requireFlowJsonTypes(child, descriptor.getElementDescriptor(index), "$path/$key", depth + 1)
    }
    for (index in 0 until descriptor.elementsCount) {
        val key = descriptor.getElementName(index)
        require(descriptor.isElementOptional(index) || key in value) { "$path/$key: required field" }
    }
}

private const val MAX_FLOW_JSON_DEPTH = 64

/** Applies the depth cap even to unknown config fields before parsing. */
internal fun requireFlowJsonNesting(json: String, maxDepth: Int = MAX_FLOW_JSON_DEPTH) {
    var depth = 0
    var inString = false
    var escaped = false
    for (char in json) {
        if (inString) {
            when {
                escaped -> escaped = false
                char == '\\' -> escaped = true
                char == '"' -> inString = false
            }
        } else {
            when (char) {
                '"' -> inString = true
                '{', '[' -> {
                    depth++
                    require(depth <= maxDepth) { "Flow JSON nesting exceeds $maxDepth" }
                }
                '}', ']' -> depth--
            }
        }
    }
}
