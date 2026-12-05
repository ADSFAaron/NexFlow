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

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Format and feature declarations exported by the installed build for generators. */
@Serializable
data class FlowCapabilities(
    @SerialName("app_version") val appVersion: String,
    val flavor: String,
    @SerialName("android_api") val androidApi: Int,
    @SerialName("current_schema") val currentSchema: Int,
    @SerialName("accepted_schemas") val acceptedSchemas: List<Int>,
    @SerialName("typed_actions") val typedActions: List<String>,
    @SerialName("typed_locators") val typedLocators: List<String>,
    @SerialName("typed_capabilities") val typedCapabilities: List<String>,
    @SerialName("typed_window_types") val typedWindowTypes: List<String>,
    @SerialName("action_catalog") val actionCatalog: FlowCatalog,
    @SerialName("typed_locators_by_action") val typedLocatorsByAction: Map<String, List<String>> = emptyMap(),
) {
    fun encode(): String = json.encodeToString(serializer(), this) + "\n"

    fun locationErrors(flow: FlowJson): List<ValidationError> = buildList {
        for (use in inspectFlowExecution(flow).locators) {
            val actionIndex = use.field.substringAfter("actions[").substringBefore(']').toIntOrNull()
            val actionType = actionIndex?.let { flow.actions.getOrNull(it)?.type }
            val accepted = typedLocatorsByAction[actionType] ?: typedLocators
            if (use.type !in accepted) {
                add(ValidationError("${use.field}.kind", "${use.type} is unavailable for this action in this build"))
            }
            if (use.window.name !in typedWindowTypes) {
                add(ValidationError("${use.field}.window", "${use.window} is unavailable in this build"))
            }
        }
    }

    companion object {
        private val json = Json { prettyPrint = true }
    }
}
