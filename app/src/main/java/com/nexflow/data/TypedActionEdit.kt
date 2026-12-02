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

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.V2Actions
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

internal fun Flow.applyTypedActionEdit(
    original: Action,
    configText: String,
    policyText: String,
    completeBinding: Boolean,
    actionRejection: (Flow, Action) -> String?,
): Flow {
    require(schemaVersion == 2 && V2Actions.contains(original.type.name)) { "Expected a typed v2 action" }
    val latest = actions.singleOrNull { it.id == original.id }
    require(latest != null && latest.type == original.type && latest.configJson == original.configJson &&
        latest.policy == original.policy && latest.origin == original.origin
    ) { "This step changed while the editor was open. Reopen it and try again." }

    FlowSerializer.checkDocumentBounds(configText)
    val config = Json.parseToJsonElement(configText) as? JsonObject
        ?: throw IllegalArgumentException("Expected config to be a JSON object")
    val policy = policyText.takeIf { it.isNotBlank() }?.let(FlowSerializer::decodeActionPolicy)
    val origin = latest.origin?.let {
        if (completeBinding && it.bindingStatus == BindingStatus.NEEDS_BINDING) {
            it.copy(bindingStatus = BindingStatus.VERIFIED)
        } else it
    }
    val edited = latest.copy(configJson = config, policy = policy, origin = origin)
    val updated = copy(actions = actions.map { if (it.id == latest.id) edited else it }).validateV2Edit()
    if (origin?.bindingStatus != BindingStatus.NEEDS_BINDING) {
        actionRejection(updated, edited)?.let { throw IllegalArgumentException(LogText.debug(it)) }
    }
    return updated
}
