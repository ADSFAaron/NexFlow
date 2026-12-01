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

import com.nexflow.core.flowschema.FlowExecution
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

sealed interface ScheduledRun<out T> {
    data class Finished<T>(val result: T) : ScheduledRun<T>
    data object UiBusy : ScheduledRun<Nothing>
    data object UiQueueFull : ScheduledRun<Nothing>
    data object UiQueueTimedOut : ScheduledRun<Nothing>
    data object RunTimedOut : ScheduledRun<Nothing>
    data object PauseTimedOut : ScheduledRun<Nothing>
}

/** One instance per runtime. Screens are exclusively leased to one whole run at a time. */
class FlowRunScheduler {
    private val lock = Any()
    private val queue = ArrayDeque<Ticket>()
    private var owner: Ticket? = null

    private class Ticket {
        val admitted = CompletableDeferred<Unit>()
    }

    /**
     * A timed-out or cancelled block must finish cleaning up its platform requests before
     * returning. The screen remains leased until that cleanup completes.
     */
    suspend fun <T> run(
        execution: FlowExecution,
        needsScreen: Boolean,
        control: RunControl? = null,
        block: suspend () -> T,
    ): ScheduledRun<T> {
        require(execution.queueTimeoutMs >= 0)
        require(execution.runTimeoutMs > 0)
        require(execution.pauseExpiryMs > 0)
        val lease = Lease(execution.queueTimeoutMs, needsScreen)
        try {
            lease.acquire()
            control?.running()
            return withTimeoutOrNull(execution.runTimeoutMs) {
                val result = withContext(ScreenLease(execution.pauseExpiryMs, lease::whileReleased)) { block() }
                ScheduledRun.Finished(result)
            } ?: ScheduledRun.RunTimedOut
        } catch (abort: QueueAborted) {
            return abort.outcome
        } catch (_: PauseExpired) {
            return ScheduledRun.PauseTimedOut
        } finally {
            lease.release()
        }
    }

    private inner class Lease(private val queueTimeoutMs: Long, private val needsScreen: Boolean) {
        private var ticket: Ticket? = null

        suspend fun acquire() {
            currentCoroutineContext().ensureActive()
            if (!needsScreen) return
            val next = Ticket()
            ticket = next
            when (admit(next, queueTimeoutMs > 0)) {
                Admission.BUSY -> throw QueueAborted(ScheduledRun.UiBusy)
                Admission.FULL -> throw QueueAborted(ScheduledRun.UiQueueFull)
                Admission.WAIT -> {
                    val acquired = withTimeoutOrNull(queueTimeoutMs) { next.admitted.await() }
                    if (acquired == null) throw QueueAborted(ScheduledRun.UiQueueTimedOut)
                }
                Admission.READY -> Unit
            }
            currentCoroutineContext().ensureActive()
        }

        suspend fun whileReleased(block: suspend () -> Unit) {
            release()
            block()
            acquire()
        }

        fun release() {
            ticket?.let(this@FlowRunScheduler::release)
            ticket = null
        }
    }

    private class QueueAborted(val outcome: ScheduledRun<Nothing>) : CancellationException()

    private fun admit(ticket: Ticket, canWait: Boolean): Admission = synchronized(lock) {
        when {
            owner == null -> {
                owner = ticket
                Admission.READY
            }
            !canWait -> Admission.BUSY
            queue.size == MAX_QUEUED_RUNS -> Admission.FULL
            else -> {
                queue.addLast(ticket)
                Admission.WAIT
            }
        }
    }

    private fun release(ticket: Ticket) {
        val next = synchronized(lock) {
            if (owner !== ticket) {
                queue.remove(ticket)
                null
            } else {
                queue.removeFirstOrNull().also { owner = it }
            }
        }
        next?.admitted?.complete(Unit)
    }

    private enum class Admission { READY, WAIT, BUSY, FULL }

    private companion object {
        const val MAX_QUEUED_RUNS = 20
    }
}
