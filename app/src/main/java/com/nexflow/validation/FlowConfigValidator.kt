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
package com.nexflow.validation

import com.nexflow.FlavorFeatures
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.validateConfig
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.FlowJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Adds the device's installed-package check to the shared JVM catalog rules. */
class FlowConfigValidator(
    private val isInstalled: (String) -> Boolean = { true },
) {
    private val catalog = FlowCatalog.bundled

    fun trigger(type: TriggerType, config: JsonObject, prefix: String): List<String> =
        config(config, catalog.triggers.getValue(type.name), prefix, type.name)

    fun condition(type: ConditionType, config: JsonObject, prefix: String): List<String> =
        config(config, catalog.conditions.getValue(type.name), prefix, type.name)

    fun action(type: ActionType, config: JsonObject, prefix: String): List<String> =
        config(config, catalog.actions.getValue(type.name), prefix, type.name)

    fun validate(flow: FlowJson): List<String> = buildList {
        flow.triggers.forEachIndexed { i, t ->
            val type = TriggerType.entries.find { it.name == t.type }?.takeIf { it !in FlavorFeatures.hiddenTriggerTypes }
            if (type == null) add("triggers[$i].type: unknown or unavailable trigger type \"${t.type}\"")
            else addAll(trigger(type, t.config, "triggers[$i]"))
        }
        flow.conditions.forEachIndexed { i, c ->
            val type = ConditionType.fromId(c.type)
            if (type == null) add("conditions[$i].type: unknown condition type \"${c.type}\"")
            else addAll(condition(type, c.config, "conditions[$i]"))
        }
        flow.actions.forEachIndexed { i, a ->
            val type = ActionType.entries.find { it.name == a.type }?.takeIf { it !in FlavorFeatures.hiddenActionTypes }
            if (type == null) add("actions[$i].type: unknown or unavailable action type \"${a.type}\"")
            else addAll(action(type, a.config, "actions[$i]"))
        }
    }

    private fun config(
        config: JsonObject,
        entry: FlowCatalog.StepEntry,
        prefix: String,
        typeName: String,
    ): List<String> = buildList {
        addAll(entry.validateConfig(typeName, config, prefix).map { "${it.field}: ${it.message}" })
        config.forEach { (key, value) ->
            val input = entry.keys[key]?.input
            val content = (value as? JsonPrimitive)?.contentOrNull.orEmpty()
            if ((input == "AppPicker" || input == "ShortcutPackage") && content.isNotBlank() && !isInstalled(content)) {
                add(
                    "$prefix.config.$key: \"$content\" is not installed on this device. " +
                        "Call search_installed_apps and use a package_name it returns.",
                )
            }
        }
    }
}
