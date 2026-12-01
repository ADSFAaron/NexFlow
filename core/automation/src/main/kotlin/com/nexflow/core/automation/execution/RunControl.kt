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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

enum class RunPhase {
    QUEUED, RUNNING, PAUSING, PAUSED, WAITING_USER,
    SUCCEEDED, FAILED, CANCELLED, INTERRUPTED, OUTCOME_UNKNOWN,
}

data class RunControlState(val phase: RunPhase, val reason: String? = null)

/** Pause requests are cooperative. The interpreter checks them between whole platform steps. */
class RunControl(private val recordState: suspend (RunControlState) -> Unit = {}) {
    private val lock = Any()
    private val mutableState = MutableStateFlow(RunControlState(RunPhase.QUEUED))
    val state: StateFlow<RunControlState> = mutableState.asStateFlow()

    private var pending: CompletableDeferred<Unit>? = null

    fun requestPause(): Boolean = synchronized(lock) {
        if (mutableState.value.phase != RunPhase.RUNNING) return false
        pending = CompletableDeferred()
        mutableState.value = RunControlState(RunPhase.PAUSING)
        true
    }

    fun resume(): Boolean = synchronized(lock) {
        if (mutableState.value.phase != RunPhase.PAUSED && mutableState.value.phase != RunPhase.WAITING_USER) {
            return false
        }
        pending?.complete(Unit) == true
    }

    internal suspend fun running() {
        val state = RunControlState(RunPhase.RUNNING)
        mutableState.value = state
        recordState(state)
    }

    internal suspend fun checkpoint() {
        currentCoroutineContext().ensureActive()
        val gate = synchronized(lock) { pending } ?: return
        recordState(RunControlState(RunPhase.PAUSING))
        park(gate, RunControlState(RunPhase.PAUSED))
    }

    internal suspend fun waitForUser(message: String) {
        val gate = synchronized(lock) {
            pending ?: CompletableDeferred<Unit>().also { pending = it }
        }
        park(gate, RunControlState(RunPhase.WAITING_USER, message))
    }

    private suspend fun park(gate: CompletableDeferred<Unit>, state: RunControlState) {
        val lease = checkNotNull(currentCoroutineContext()[ScreenLease]) { "Run has no pausable scheduler" }
        lease.whileReleased {
            mutableState.value = state
            recordState(state)
            if (withTimeoutOrNull(lease.pauseExpiryMs) { gate.await() } == null) throw PauseExpired()
            val queued = RunControlState(RunPhase.QUEUED)
            synchronized(lock) {
                pending = null
                mutableState.value = queued
            }
            recordState(queued)
        }
        running()
    }

    /** The controller records the terminal result after platform cleanup has finished. */
    fun finish(phase: RunPhase, reason: String? = null) = synchronized(lock) {
        require(phase in TERMINAL_PHASES)
        pending?.cancel()
        pending = null
        mutableState.value = RunControlState(phase, reason)
    }

    private companion object {
        val TERMINAL_PHASES = setOf(RunPhase.SUCCEEDED, RunPhase.FAILED, RunPhase.CANCELLED,
            RunPhase.INTERRUPTED, RunPhase.OUTCOME_UNKNOWN)
    }
}

internal class PauseExpired : CancellationException()

internal class ScreenLease(
    val pauseExpiryMs: Long,
    val whileReleased: suspend (suspend () -> Unit) -> Unit,
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ScreenLease>
}
