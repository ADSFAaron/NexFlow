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
package com.nexflow.core.automation.model

import com.nexflow.core.automation.interpreter.ExpressionEvaluator
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * This flow with every step that uses the variable [from] using [to] instead: `{{from}}`
 * references, and the settings that hold a bare variable name. A global is named with its `g:`
 * prefix, the way steps refer to it. The declarations in [Flow.variables] are left as they are.
 */
fun Flow.renameVariableReferences(from: String, to: String): Flow {
    if (from == to) return this

    // Text and lists of text are what a run fills in; the nested objects describe screen targets
    // and gestures, which it does not.
    fun template(value: JsonElement): JsonElement = when {
        value is JsonPrimitive && value.isString ->
            JsonPrimitive(ExpressionEvaluator.renameReference(value.content, from, to))
        value is JsonArray -> JsonArray(value.map(::template))
        else -> value
    }

    fun renamed(config: JsonObject, nameKeys: Set<String> = emptySet()) = JsonObject(
        config.mapValues { (key, value) ->
            val holdsTheName = key in nameKeys && value is JsonPrimitive && value.isString && value.content.trim() == from
            if (holdsTheName) JsonPrimitive(to) else template(value)
        },
    )

    return copy(
        triggers = triggers.map { it.copy(configJson = renamed(it.configJson)) },
        conditions = conditions.map { it.copy(configJson = renamed(it.configJson)) },
        actions = actions.map { it.copy(configJson = renamed(it.configJson, variableNameKeys(it.type))) },
    )
}

/** The settings of a step of [type] whose value is a variable's name, without braces. */
private fun variableNameKeys(type: ActionType): Set<String> = when (type) {
    ActionType.SET_VARIABLE -> setOf("variable_name", "name")
    ActionType.HTTP_REQUEST -> setOf("response_var")
    ActionType.ASK_INPUT, ActionType.IMAGE_EDIT, ActionType.TEXT_TRANSFORM -> setOf("output_variable")
    ActionType.UI_QUERY -> setOf("output_variable", "status_variable")
    else -> emptySet()
}
