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
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/** Serializable mirror of the .flow JSON format. See docs/FLOW_SCHEMA.md for field semantics. */
@Serializable
data class FlowJson(
    @SerialName("schema_version") val schemaVersion: Int,
    val id: String,
    val name: String,
    val description: String,
    val author: String? = null,
    val icon: String? = null,
    @SerialName("icon_color") val iconColor: String? = null,
    val tags: List<String>,
    val enabled: Boolean,
    @SerialName("created_at") val createdAt: String,
    @SerialName("updated_at") val updatedAt: String,
    val triggers: List<TriggerJson>,
    @SerialName("trigger_logic") val triggerLogic: String,
    val conditions: List<ConditionJson>,
    val actions: List<ActionJson>,
    val variables: List<VariableJson>,
    /**
     * Global variables this flow references as `{{g:name}}`. Declared here so an exported flow
     * stays runnable on another device — the importer creates any that are missing. Optional:
     * files written before global variables existed simply omit it.
     */
    @SerialName("global_variables") val globalVariables: List<GlobalVariableJson> = emptyList(),
    val requirements: FlowRequirements? = null,
    val execution: FlowExecution? = null,
    val assets: List<FlowAsset>? = null,
    val source: FlowSource? = null,
)

/**
 * A global variable *declaration* carried by an exported flow. Only the default value travels —
 * the live value is device state (a counter mid-count means nothing on another phone), so an
 * imported global starts at its default.
 */
@Serializable
data class GlobalVariableJson(
    val name: String,
    val type: String,
    @SerialName("default_value") val defaultValue: String,
)

@Serializable
data class TriggerJson(
    val id: String,
    val type: String,
    val config: JsonObject,
)

@Serializable
data class ConditionJson(
    val id: String,
    val type: String,
    val config: JsonObject,
    val negate: Boolean,
)

@Serializable
data class ActionJson(
    val id: String,
    val type: String,
    val config: JsonObject,
    val order: Int,
    val enabled: Boolean,
    val policy: ActionPolicy? = null,
    val origin: ActionOrigin? = null,
)

@Serializable
data class VariableJson(
    val name: String,
    val type: String,
    @SerialName("default_value")
    @Serializable(with = ExactVariableValueSerializer::class)
    val defaultValue: JsonElement,
    /**
     * Ask for the value each time the user runs the flow by hand; the default pre-fills the
     * question. Runs nobody is there to answer (a trigger, a widget) use the default.
     */
    @SerialName("ask_on_run") val askOnRun: Boolean = false,
    /** The question shown when [askOnRun]; the variable's name when absent. */
    val prompt: String? = null,
)

/** Preserve a numeric token without converting it to a floating-point value on export. */
private object ExactVariableValueSerializer : KSerializer<JsonElement> by JsonElement.serializer() {
    private val jsonNumber = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?")

    @OptIn(ExperimentalSerializationApi::class)
    override fun serialize(encoder: Encoder, value: JsonElement) {
        val exact = if (value is JsonPrimitive && !value.isString && jsonNumber.matches(value.content)) {
            JsonUnquotedLiteral(value.content)
        } else value
        encoder.encodeSerializableValue(JsonElement.serializer(), exact)
    }
}
