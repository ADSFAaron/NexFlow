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
package com.nexflow.ai

import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.requirementsFor

/**
 * Applies an assistant revision onto the flow it revises.
 *
 * The assistant is only told about, and can only set, a flow's name, description, trigger logic,
 * triggers and actions ([FlowDraftMapper] builds the rest with empty defaults). Saving its
 * proposal as-is would therefore reset everything else the user set up by hand — the icon and
 * its colour, tags, the flow-level conditions, declared variables and when the flow was created.
 *
 * So the stored flow is the base and the proposal is laid over only what the assistant owns.
 * Starting from the stored flow, rather than copying the preserved fields one by one out of it,
 * means a field added to the flow later is kept by default instead of silently lost.
 */
object FlowEditMerge {

    /** [existing] as stored (secrets real), [proposal] with its placeholders already restored. */
    fun apply(existing: FlowJson, proposal: FlowJson): FlowJson {
        val merged = lay(existing, proposal)
        if (merged.schemaVersion != 2) return merged
        return merged.copy(requirements = FlowCatalog.bundled.requirementsFor(merged))
    }

    /**
     * A screen step is taken from the stored flow, not from the proposal's copy of it: the user may
     * have rebound or deleted it since. The assistant only says where it goes and whether it is on.
     */
    private fun screenStepsFrom(existing: FlowJson, proposed: List<ActionJson>): List<ActionJson> {
        val stored = existing.actions.associateBy { it.id }
        return proposed.mapNotNull { action ->
            if (!AssistantSteps.isKept(action.type, action.config)) return@mapNotNull action
            stored[action.id]?.copy(order = action.order, enabled = action.enabled)
        }
    }

    private fun lay(existing: FlowJson, proposal: FlowJson): FlowJson = existing.copy(
        name = proposal.name,
        description = proposal.description,
        // Left for the assistant to set; until it does, the flow keeps the one it has.
        icon = proposal.icon ?: existing.icon,
        iconColor = proposal.iconColor ?: existing.iconColor,
        triggerLogic = proposal.triggerLogic,
        triggers = proposal.triggers,
        actions = screenStepsFrom(existing, proposal.actions),
        updatedAt = proposal.updatedAt,
    )
}
