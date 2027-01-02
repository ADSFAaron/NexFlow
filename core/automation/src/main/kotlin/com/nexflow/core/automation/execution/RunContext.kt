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
package com.nexflow.core.automation.execution

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.hasGuardedUiSteps
import java.util.UUID
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Persisted before the first platform request associated with the step. */
interface RunEvents {
    suspend fun update(id: String, state: RunControlState)
    suspend fun dispatchIntent(id: String, actionId: String)
}

/** Identifies one execution and the flow version captured when it began. */
class RunContext(
    val flow: Flow,
    val id: String = UUID.randomUUID().toString(),
    private val events: RunEvents? = null,
    debug: RunDebugOptions = RunDebugOptions(),
) : AbstractCoroutineContextElement(Key) {
    data class UiDispatch(val action: Action, val depth: Int, val iteration: Int) {
        fun uncertaintyMessage(): String = uiOutcomeUnknown(action)
    }

    @Volatile
    var pendingUiDispatch: UiDispatch? = null
        private set

    /** Null for a plain run, which nothing can pause; see [hasGuardedUiSteps]. */
    val control: RunControl? = if (flow.hasGuardedUiSteps || debug != RunDebugOptions()) {
        RunControl(debug) { state -> events?.update(id, state) }
    } else null

    internal suspend fun recordDispatchIntent(action: Action) {
        events?.dispatchIntent(id, action.id)
    }

    internal lateinit var outputs: RunOutputs

    /**
     * Set when a step was passed over because it could not be done, so the run must not be
     * reported as a success. Holds the first such step's reason.
     */
    @Volatile
    var notDone: String? = null
        private set

    internal fun recordNotDone(note: String?) {
        if (notDone == null) notDone = note?.takeIf(LogText::isEncoded) ?: LogText.of("steps_not_done")
    }

    internal var currentDepth: Int = 0
    internal var currentIteration: Int = 0

    /** Called at the boundary where Android may have received a side effect. */
    internal fun markUiDispatch(action: Action) {
        pendingUiDispatch = UiDispatch(action, currentDepth, currentIteration)
    }

    internal fun finishStep() {
        pendingUiDispatch = null
    }

    companion object Key : CoroutineContext.Key<RunContext> {
        fun uiOutcomeUnknown(action: Action): String =
            if (action.type == ActionType.UI_TAP) LogText.of("ui_tap_outcome_unknown", action.id)
            else LogText.of("ui_node_outcome_unknown", action.id)
    }
}
