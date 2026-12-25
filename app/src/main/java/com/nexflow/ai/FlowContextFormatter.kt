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

import com.nexflow.core.automation.model.Flow
import com.nexflow.ui.common.FlowIcons

/**
 * Renders an existing flow as the context preamble for "edit this flow with Gemini".
 *
 * The shape deliberately mirrors `create_flow`'s arguments (uppercase type name + config as a
 * JSON-encoded string, see [AiTools]) so the model can echo the flow back with one part changed
 * instead of re-deriving the whole thing from prose.
 */
object FlowContextFormatter {

    fun format(flow: Flow): String = buildString {
        appendLine(
            "CURRENT FLOW — the user opened this existing flow and wants to modify it. " +
                "When they ask for a change, call create_flow with the COMPLETE revised flow: " +
                "every trigger and action listed below, with their change applied. Never send only " +
                "the changed parts — the app replaces this flow with whatever you send. If they " +
                "just ask what the flow does, answer in prose without calling create_flow.",
        )
        appendLine()
        appendLine("name: ${flow.name}")
        if (flow.description.isNotBlank()) appendLine("description: ${flow.description}")
        appendLine("trigger_logic: ${flow.triggerLogic.name}")
        // The look the flow has now, so the model knows there is one to keep. It is only told what
        // it could say back: an icon or colour the picker can't produce stays as it is, unmentioned.
        FlowIcons.canonicalKey(flow.icon)?.let { appendLine("icon: $it") }
        FlowIcons.colorName(flow.iconColor)?.let { appendLine("icon_color: $it") }

        appendLine("triggers:")
        if (flow.triggers.isEmpty()) {
            appendLine("  (none — this flow only runs manually)")
        } else {
            flow.triggers.forEach { appendLine("  - ${it.type.name} config: ${it.configJson}") }
        }

        appendLine("actions:")
        if (flow.actions.isEmpty()) {
            appendLine("  (none)")
        } else {
            flow.actions.sortedBy { it.order }.forEachIndexed { index, action ->
                val disabled = if (action.enabled) "" else " (disabled)"
                val step = if (AssistantSteps.isKept(action.type.name, action.configJson)) {
                    "${AssistantSteps.KEPT}$disabled config: {\"${AssistantSteps.REF}\":\"${action.id}\"}" +
                        " — a ${action.type.name} step"
                } else {
                    "${AssistantSteps.nameOf(action.type.name, action.configJson)}$disabled config: ${action.configJson}"
                }
                appendLine("  ${index + 1}. $step")
            }
        }
        if (flow.actions.any { AssistantSteps.isKept(it.type.name, it.configJson) }) {
            appendLine(
                "${AssistantSteps.KEPT} stands for a screen step you cannot read or change. Send every one of " +
                    "them back exactly once, with the same type and config, wherever it belongs in the order. " +
                    "You cannot add or remove them; if asked to, say the user can do that in the flow editor.",
            )
        }

        if (flow.variables.isNotEmpty()) {
            appendLine("variables (referenced as {{name}}):")
            flow.variables.forEach { appendLine("  - ${it.name}: ${it.type.name} = ${it.defaultValue}") }
        }

        // Only the count: what a condition checks (a Wi-Fi name, a place) isn't sent. The app keeps
        // them and the variables above as they are when a revision is saved.
        if (flow.conditions.isNotEmpty()) {
            appendLine(
                "conditions: ${flow.conditions.size} flow-level condition(s) guard this flow. They stay " +
                    "exactly as they are and you cannot see or change them, so never say you removed or edited one.",
            )
        }
    }.trimEnd()
}
