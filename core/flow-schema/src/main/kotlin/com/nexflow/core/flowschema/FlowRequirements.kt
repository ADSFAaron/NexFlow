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
import kotlinx.serialization.json.JsonObject

@Serializable
data class FlowRequirements(
    @SerialName("min_app_version") val minAppVersion: String,
    val flavors: List<String>,
    val capabilities: List<String>,
)

/** Numeric version segments ensure 1.10 sorts after 1.9. */
val appVersionOrder: Comparator<String> = Comparator { a, b ->
    val x = a.split('.').map { it.toIntOrNull() ?: 0 }
    val y = b.split('.').map { it.toIntOrNull() ?: 0 }
    (0 until maxOf(x.size, y.size)).asSequence()
        .map { x.getOrElse(it) { 0 }.compareTo(y.getOrElse(it) { 0 }) }
        .firstOrNull { it != 0 } ?: 0
}

/** Unknown steps and fields are reported by FlowSchemaValidator. */
fun FlowCatalog.requirementsFor(flow: FlowJson): FlowRequirements {
    val uiCapabilities = if (flow.schemaVersion == 2) inspectFlowExecution(flow).capabilities else emptySet()
    return requirementsFor(flow, uiCapabilities)
}

internal fun FlowCatalog.requirementsFor(flow: FlowJson, uiCapabilities: Set<String>): FlowRequirements {
    var minimum = formatSince[flow.schemaVersion] ?: "0"
    val supported = mutableSetOf("github", "play")
    if (uiCapabilities.isNotEmpty()) supported.remove("play")
    val capabilities = uiCapabilities.toSortedSet()
    fun include(entry: FlowCatalog.StepEntry?, config: JsonObject) {
        if (entry == null) return
        minimum = maxOf(minimum, entry.since, appVersionOrder)
        for (key in config.keys) {
            entry.keys[key]?.let { minimum = maxOf(minimum, it.since, appVersionOrder) }
        }
        supported.retainAll(entry.flavors.toSet())
        capabilities.addAll(entry.capabilities)
    }
    flow.triggers.forEach { include(triggers[it.type], it.config) }
    flow.conditions.forEach { include(conditions[it.type.trim().uppercase()], it.config) }
    flow.actions.forEach { include(actions[it.type], it.config) }
    return FlowRequirements(minimum, supported.sorted(), capabilities.toList())
}
