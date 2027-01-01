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
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.retarget
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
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
    ).retargetWaitBefore(actionId, action.recordedTarget(), target).validateV2Edit()
}

/** The step's current `target`, if it has one this build can read. */
internal fun Action.recordedTarget(): TargetSpec? =
    configJson[RECORDABLE_TARGET_KEY]?.let { runCatching { Json.decodeFromJsonElement<TargetSpec>(it) }.getOrNull() }

/**
 * The element a wait or check step looks for: the target of its last condition about one, which
 * is what the step list shows and what a recorded wait was built around.
 */
internal fun Action.waitTarget(): TargetSpec? =
    if (type != ActionType.UI_WAIT && type != ActionType.UI_ASSERT) null
    else policy?.preconditions?.filterIsInstance<UiPredicate.ForTarget>()?.lastOrNull()?.target

/**
 * Points a wait or check step's [waitTarget] at [target]. Its other conditions — the app in front,
 * other elements — stay as they are, and the target's app joins the allowed packages.
 */
internal fun Flow.retargetWait(actionId: String, target: TargetSpec): Flow {
    val metadata = requireNotNull(metadata) { "Waits on elements need a v2 flow" }
    val action = actions.singleOrNull { it.id == actionId } ?: throw IllegalArgumentException("No step $actionId")
    val old = action.waitTarget() ?: throw IllegalArgumentException("Step $actionId waits for no element")
    val policy = requireNotNull(action.policy)
    val pkg = (target.primary as? Locator.Node)?.packageName ?: throw IllegalArgumentException("Expected a node")
    val packages = (metadata.execution.allowedPackages + pkg).distinct()
    return copy(
        actions = actions.map { if (it.id == actionId) it.copy(policy = policy.retarget(old, target)) else it },
        metadata = metadata.copy(execution = metadata.execution.copy(allowedPackages = packages)),
    ).validateV2Edit()
}

/**
 * A recorded step comes with a wait in front of it that holds the run until the page it needs is
 * up. These keep that pairing through edits: a wait that is left in front of a different step, or
 * after a different step, would otherwise hold for a page that never comes and stall the run.
 */
private fun List<Action>.waitNeighbours(): Map<String, Pair<String?, String?>> =
    withIndex().filter { it.value.type == ActionType.UI_WAIT }.associate { (i, wait) ->
        wait.id to (getOrNull(i - 1)?.id to getOrNull(i + 1)?.id)
    }

/**
 * The rows that are deleted with a step: the wait that guards it, the step, and for an If,
 * Repeat or menu the markers of its block.
 */
internal fun Flow.stepWithGuard(id: String): List<Action> {
    val sorted = actions.sortedBy { it.order }
    val index = sorted.indexOfFirst { it.id == id }
    if (index < 0) return emptyList()
    val step = sorted[index]
    // A wait in front of a block marker is the user's own step, not the marker's guard.
    val guard = sorted.getOrNull(index - 1)?.takeIf {
        it.type == ActionType.UI_WAIT && step.type != ActionType.UI_WAIT && step.type !in BLOCK_MARKERS
    }
    return listOfNotNull(guard, step) + sorted.markersOf(index)
}

/** Deletes a step and its guard, then relaxes the waits whose neighbours changed. */
internal fun Flow.withoutStep(id: String): Flow {
    val dropped = stepWithGuard(id).map { it.id }.toSet()
    val kept = actions.sortedBy { it.order }.filter { it.id !in dropped }
    return copy(actions = kept.mapIndexed { i, a -> a.copy(order = i) }).relaxWaitsMovedFrom(this)
}

/** Puts back what [withoutStep] removed, each at the position it had. */
internal fun Flow.withSteps(restored: List<Action>): Flow {
    val sorted = actions.sortedBy { it.order }.toMutableList()
    restored.sortedBy { it.order }.forEach { sorted.add(it.order.coerceIn(0, sorted.size), it) }
    return copy(actions = sorted.mapIndexed { i, a -> a.copy(order = i) })
}

/**
 * A wait whose neighbours differ from [before] holds only for what is still true wherever it now
 * stands: the app in front, and the element of the step after it. The page check, which was
 * about what the step before it brought up, is dropped.
 */
internal fun Flow.relaxWaitsMovedFrom(before: Flow): Flow {
    val sorted = actions.sortedBy { it.order }
    val was = before.actions.sortedBy { it.order }.waitNeighbours()
    val moved = sorted.waitNeighbours().filter { (id, around) -> id in was && was[id] != around }
    if (moved.isEmpty()) return this
    return copy(actions = actions.map { action ->
        val next = moved[action.id]?.second ?: return@map action
        val policy = action.policy ?: return@map action
        val target = actions.singleOrNull { it.id == next }?.recordedTarget()
        val pkg = (target?.primary as? Locator.Node)?.packageName
            ?: policy.preconditions.filterIsInstance<UiPredicate.AppForeground>().lastOrNull()?.packageName
        action.copy(policy = policy.copy(
            preconditions = listOfNotNull(pkg?.let(UiPredicate::AppForeground), target?.let(UiPredicate::TargetPresent)),
        ))
    })
}

/**
 * Points the wait right before [actionId] from [old] to [new]. A recorded step waits for its own
 * target first; left alone, that wait would keep looking for the element the step no longer uses
 * and the run would stall there.
 */
internal fun Flow.retargetWaitBefore(actionId: String, old: TargetSpec?, new: TargetSpec): Flow {
    if (old == null || old == new) return this
    val sorted = actions.sortedBy { it.order }
    val index = sorted.indexOfFirst { it.id == actionId }
    val wait = sorted.getOrNull(index - 1)?.takeIf { it.type == ActionType.UI_WAIT } ?: return this
    val policy = wait.policy ?: return this
    val moved = policy.retarget(old, new)
    if (moved == policy) return this
    return copy(actions = actions.map { if (it.id == wait.id) it.copy(policy = moved) else it })
}
