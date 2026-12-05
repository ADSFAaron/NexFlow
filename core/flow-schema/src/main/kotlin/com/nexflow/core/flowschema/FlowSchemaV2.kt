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
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** JSON Schema for the v2 wire shape. FlowSchemaValidator also checks cross-field rules. */
object FlowSchemaV2 {
    fun generate(catalog: FlowCatalog = FlowCatalog.bundled): JsonObject = SchemaWriter(catalog).write()
}

@OptIn(ExperimentalSerializationApi::class)
private class SchemaWriter(private val catalog: FlowCatalog) {
    private val definitions = linkedMapOf<String, JsonObject>()

    fun write(): JsonObject {
        val triggers = step(TriggerJson.serializer().descriptor, catalog.triggers)
        val conditions = step(ConditionJson.serializer().descriptor, catalog.conditions)
        val actions = step(
            ActionJson.serializer().descriptor,
            catalog.actions - setOf("SIMULATE_TAP", "SIMULATE_SWIPE"),
            V2Actions.configDescriptors(),
        )
        val flow = record(
            FlowJson.serializer().descriptor,
            overrides = mapOf(
                "schema_version" to obj("const" to JsonPrimitive(2)),
                "requirements" to schema(FlowRequirements.serializer().descriptor),
                "execution" to schema(FlowExecution.serializer().descriptor),
                "assets" to arrayOfItems(schema(FlowAsset.serializer().descriptor)),
                "triggers" to arrayOfItems(triggers),
                "conditions" to arrayOfItems(conditions),
                "actions" to arrayOfItems(actions),
            ),
            required = setOf("requirements", "execution", "assets"),
        )
        return buildJsonObject {
            put("\$schema", "https://json-schema.org/draft/2020-12/schema")
            put("title", "NexFlow Flow v2")
            put("description", "Wire shape. Also validate packages, bindings, assets, execution policies and capabilities using the Flow contract.")
            flow.forEach { (key, value) -> put(key, value) }
            put("\$defs", JsonObject(definitions.toSortedMap()))
        }
    }

    private fun step(
        descriptor: SerialDescriptor,
        catalogSteps: Map<String, FlowCatalog.StepEntry>,
        structured: Map<String, SerialDescriptor> = emptyMap(),
    ): JsonObject {
        val configs = catalogSteps.mapValues { (_, step) -> config(step) } +
            structured.mapValues { (_, shape) -> schema(shape) }
        val base = record(descriptor, overrides = mapOf("type" to enumOf(configs.keys.sorted())))
        val restrictions = configs.toSortedMap().map { (type, config) ->
            obj(
                "if" to obj("properties" to obj("type" to obj("const" to JsonPrimitive(type)))),
                "then" to obj("properties" to obj("config" to config)),
            )
        }
        return JsonObject(base + ("allOf" to JsonArray(restrictions)))
    }

    private fun config(step: FlowCatalog.StepEntry): JsonObject =
        obj(
            "type" to JsonPrimitive("object"),
            "additionalProperties" to JsonPrimitive(false),
            "properties" to JsonObject(step.keys.toSortedMap().mapValues { (_, entry) ->
                buildJsonObject {
                    when (entry.valueType) {
                        FlowCatalog.ValueType.STRING -> put("type", "string")
                        FlowCatalog.ValueType.INTEGER -> {
                            put("type", "integer")
                            if (entry.unitRanges == null) {
                                entry.min?.let { put("minimum", it) }
                                entry.max?.let { put("maximum", it) }
                            }
                        }
                        FlowCatalog.ValueType.BOOLEAN -> put("type", "boolean")
                        FlowCatalog.ValueType.STRING_ARRAY -> {
                            put("type", "array")
                            put("items", kind("string"))
                        }
                    }
                }
            }),
        )

    private fun schema(descriptor: SerialDescriptor): JsonObject {
        val name = descriptor.serialName.removeSuffix("?")
        val nonNull = when (descriptor.kind) {
            PrimitiveKind.STRING -> kind("string")
            PrimitiveKind.BOOLEAN -> kind("boolean")
            PrimitiveKind.INT, PrimitiveKind.LONG -> kind("integer")
            PrimitiveKind.DOUBLE -> kind("number")
            SerialKind.ENUM -> enumOf(descriptor.elementNames.toList())
            StructureKind.LIST -> arrayOfItems(schema(descriptor.getElementDescriptor(0)))
            StructureKind.MAP -> kind("object")
            StructureKind.CLASS, StructureKind.OBJECT -> reference(name) { record(descriptor) }
            PolymorphicKind.SEALED -> if (name == "kotlinx.serialization.json.JsonElement") {
                obj()
            } else reference(name) {
                val variants = descriptor.getElementDescriptor(1)
                obj("oneOf" to JsonArray((0 until variants.elementsCount).map { index ->
                    record(variants.getElementDescriptor(index), discriminator = variants.getElementName(index))
                }))
            }
            else -> error("Unsupported Flow schema type: $name")
        }
        if (!descriptor.isNullable || nonNull.isEmpty()) return nonNull
        return obj("anyOf" to JsonArray(listOf(nonNull, kind("null"))))
    }

    private fun reference(name: String, definition: () -> JsonObject): JsonObject {
        // Mark recursive records before visiting their children.
        if (definitions.putIfAbsent(name, obj()) == null) definitions[name] = definition()
        return obj("\$ref" to JsonPrimitive("#/\$defs/$name"))
    }

    private fun record(
        descriptor: SerialDescriptor,
        overrides: Map<String, JsonObject> = emptyMap(),
        required: Set<String> = emptySet(),
        discriminator: String? = null,
    ): JsonObject {
        val fields = linkedMapOf<String, JsonObject>()
        val requiredFields = mutableListOf<String>()
        if (discriminator != null) {
            fields["kind"] = obj("const" to JsonPrimitive(discriminator))
            requiredFields += "kind"
        }
        for (index in 0 until descriptor.elementsCount) {
            val name = descriptor.getElementName(index)
            fields[name] = overrides[name] ?: schema(descriptor.getElementDescriptor(index))
            if (name in required || !descriptor.isElementOptional(index)) requiredFields += name
        }
        return buildJsonObject {
            put("type", "object")
            put("additionalProperties", false)
            put("properties", JsonObject(fields))
            if (requiredFields.isNotEmpty()) put("required", JsonArray(requiredFields.map(::JsonPrimitive)))
        }
    }

    private fun obj(vararg entries: Pair<String, kotlinx.serialization.json.JsonElement>) = JsonObject(mapOf(*entries))
    private fun kind(type: String) = obj("type" to JsonPrimitive(type))
    private fun arrayOfItems(items: JsonObject) = obj("type" to JsonPrimitive("array"), "items" to items)
    private fun enumOf(names: List<String>) = obj("enum" to JsonArray(names.map(::JsonPrimitive)))
}
