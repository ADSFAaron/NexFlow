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

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.core.flowschema.requirementsFor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

internal fun Action.uiTapConfig(): UiTapConfig =
    V2Actions.decode(type.name, configJson, "/actions/$id/config") as UiTapConfig

/** Calibrates one UI_TAP without changing its identity or policy. */
internal fun Flow.bindUiTap(actionId: String, target: TargetSpec): Flow {
    val currentMetadata = requireNotNull(metadata) { "Flow has no v2 execution settings" }
    require(schemaVersion == 2) { "Expected a v2 Flow" }
    val node = target.primary as? Locator.Node
    require(node?.packageName in currentMetadata.execution.allowedPackages) { "Target package is not allowed" }
    val action = actions.singleOrNull { it.id == actionId && it.type == ActionType.UI_TAP }
        ?: throw IllegalArgumentException("Expected one UI_TAP with id $actionId")
    val config = action.uiTapConfig()
    val bound = action.copy(
        configJson = Json.encodeToJsonElement(config.copy(target = target)).jsonObject,
        origin = action.origin?.copy(bindingStatus = BindingStatus.VERIFIED)
            ?: ActionOrigin(bindingStatus = BindingStatus.VERIFIED),
    )
    return copy(actions = actions.map { if (it === action) bound else it })
        .retargetWaitBefore(actionId, config.target, target)
        .validateV2Edit()
}

internal fun Flow.validateV2Edit(): Flow {
    val currentMetadata = requireNotNull(metadata) { "Flow has no v2 execution settings" }
    val requirements = FlowCatalog.bundled.requirementsFor(toFlowJson())
    val permitted = currentMetadata.requirements.flavors.filter { it in requirements.flavors }
    val candidate = copy(metadata = currentMetadata.copy(requirements = requirements.copy(flavors = permitted)))
    val issues = FlowSchemaValidator.validate(candidate.toFlowJson(), expectedVersion = 2)
        .filter { it.isError }
    require(issues.isEmpty()) { issues.joinToString("\n") { "${it.field}: ${it.message}" } }
    return candidate
}
