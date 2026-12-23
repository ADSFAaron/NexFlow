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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral

/**
 * Turns a 1.x (schema 1) flow into the schema 2 form, running exactly as it did before. This is the
 * one place that still knows schema 1: it is for flows already on the device when the app is
 * updated, and for producers that describe a flow in the older, simpler shape. A schema 1 *file*
 * is no longer imported.
 *
 * It never throws, and it never drops a step or a condition: a flow it cannot express in schema 2
 * comes back unchanged.
 */
object LegacyFlowUpgrade {
    /** The 1.x names of a tap and a swipe at raw coordinates, and the schema 2 step each becomes. */
    val screenStepNames: Map<String, String> = mapOf("SIMULATE_TAP" to "UI_TAP", "SIMULATE_SWIPE" to "UI_GESTURE")

    fun upgrade(flow: FlowJson, catalog: FlowCatalog = FlowCatalog.bundled): FlowJson {
        if (flow.schemaVersion != 1) return flow
        // 1.x could not hold these; a row that somehow does must not gain the right to run them.
        if (flow.actions.any { V2Actions.contains(it.type) || it.policy != null || it.origin != null }) return flow
        val upgraded = flow.copy(
            schemaVersion = 2,
            triggers = flow.triggers.map { it.copy(config = typedConfig(it.config, catalog.triggers[it.type])) },
            conditions = flow.conditions.map { condition ->
                val type = condition.type.trim().uppercase()
                condition.copy(type = type, config = typedConfig(condition.config, catalog.conditions[type]))
            },
            actions = flow.actions.map { action(it, catalog) },
            variables = flow.variables.map(::variable),
            execution = FlowExecution(),
        )
        return upgraded.copy(requirements = catalog.requirementsFor(upgraded))
    }

    private fun action(action: ActionJson, catalog: FlowCatalog): ActionJson {
        screenStepNames[action.type]?.let { type -> return action.copy(type = type, config = screenConfig(type, action.config)) }
        var config = action.config
        // Older flows and MacroDroid imports named the target variable "name".
        if (action.type == "SET_VARIABLE" && "name" in config) {
            val name = config["variable_name"] ?: config.getValue("name")
            config = JsonObject(config - "name" + ("variable_name" to name))
        }
        return action.copy(config = typedConfig(config, catalog.actions[action.type]))
    }

    /** Coordinates are text in schema 2, and all of them are written so the step stays a screen step. */
    private fun screenConfig(type: String, config: JsonObject): JsonObject {
        val allowed = ScreenGestures.keys(type)
        val fields = config.filterKeys { it in allowed }.mapValues { (_, value) -> value.text() }
        return JsonObject(ScreenGestures.complete(type, fields).mapValues { JsonPrimitive(it.value) })
    }

    /**
     * Schema 2 requires a default of the declared type. 1.x accepted anything, and a variable is
     * text while a flow runs, so one whose default is not of its type becomes a STRING variable.
     */
    @OptIn(ExperimentalSerializationApi::class)
    private fun variable(variable: VariableJson): VariableJson {
        val text = variable.defaultValue.text()
        val typed: JsonElement? = when (variable.type) {
            "STRING" -> JsonPrimitive(text)
            "INTEGER" -> text.toLongOrNull()?.let(::JsonPrimitive)
            "BOOLEAN" -> text.toBooleanStrictOrNull()?.let(::JsonPrimitive)
            // A number token, not a Double: VariableJson's serializer writes it digit for digit.
            "DECIMAL" -> text.toBigDecimalOrNull()?.let { JsonUnquotedLiteral(it.toString()) }
            else -> variable.defaultValue
        }
        return if (typed != null) variable.copy(defaultValue = typed)
        else variable.copy(type = "STRING", defaultValue = JsonPrimitive(text))
    }

    private fun JsonElement.text(): String = when (this) {
        is JsonNull -> ""
        is JsonPrimitive -> content
        else -> toString()
    }
}
