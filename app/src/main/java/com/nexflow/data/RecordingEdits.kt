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
package com.nexflow.data

import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement

private const val RECORDABLE_TARGET_KEY = "target"

/** Steps whose `target` can be filled in by recording a touch. */
val RECORDABLE_TARGET_TYPES: Set<ActionType> = setOf(
    ActionType.UI_TAP, ActionType.UI_SET_TEXT, ActionType.UI_LONG_PRESS, ActionType.UI_SET_CHECKED,
)

/**
 * Adds a recording's steps after this flow's last action. The recording's variables join the
 * flow's (the builder already avoided its names) and its apps join the allowed packages.
 */
internal fun Flow.appendRecording(recording: FlowJson): Flow {
    val metadata = requireNotNull(metadata) { "Recording needs a v2 flow" }
    val recorded = recording.toDomain()
    val next = (actions.maxOfOrNull { it.order } ?: -1) + 1
    val packages = (metadata.execution.allowedPackages + recording.execution?.allowedPackages.orEmpty()).distinct()
    return copy(
        actions = actions + recorded.actions.mapIndexed { i, action -> action.copy(order = next + i) },
        variables = variables + recorded.variables,
        metadata = metadata.copy(execution = metadata.execution.copy(allowedPackages = packages)),
    ).validateV2Edit()
}

/**
 * Points one step at the element the user touched while recording, and marks it calibrated.
 * Works for every step that takes a `target` (tap, set text, long press, set checked).
 */
internal fun Flow.bindRecordedTarget(actionId: String, target: TargetSpec): Flow {
    val metadata = requireNotNull(metadata) { "Recording needs a v2 flow" }
    val action = actions.singleOrNull { it.id == actionId } ?: throw IllegalArgumentException("No step $actionId")
    val pkg = (target.primary as? Locator.Node)?.packageName ?: throw IllegalArgumentException("Expected a node")
    val bound = action.copy(
        configJson = JsonObject(action.configJson + (RECORDABLE_TARGET_KEY to Json.encodeToJsonElement(target))),
        origin = action.origin?.copy(bindingStatus = BindingStatus.VERIFIED)
            ?: ActionOrigin(bindingStatus = BindingStatus.VERIFIED),
    )
    val packages = (metadata.execution.allowedPackages + pkg).distinct()
    return copy(
        actions = actions.map { if (it.id == actionId) bound else it },
        metadata = metadata.copy(execution = metadata.execution.copy(allowedPackages = packages)),
    ).validateV2Edit()
}
