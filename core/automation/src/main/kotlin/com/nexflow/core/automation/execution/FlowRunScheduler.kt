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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeMark
import kotlin.time.TimeSource

sealed interface ScheduledRun<out T> {
    data class Finished<T>(val result: T) : ScheduledRun<T>
    data object UiBusy : ScheduledRun<Nothing>
    data object UiQueueFull : ScheduledRun<Nothing>
    data object UiQueueTimedOut : ScheduledRun<Nothing>
    data object RunTimedOut : ScheduledRun<Nothing>
    data object PauseTimedOut : ScheduledRun<Nothing>
}

/** One instance per runtime. Screens are exclusively leased to one whole run at a time. */
class FlowRunScheduler(private val timeSource: TimeSource = TimeSource.Monotonic) {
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
        val lease = Lease(execution.queueTimeoutMs, execution.pauseExpiryMs, needsScreen)
        try {
            lease.acquire()
            if (control == null) {
                return withTimeoutOrNull(execution.runTimeoutMs) { ScheduledRun.Finished(block()) }
                    ?: ScheduledRun.RunTimedOut
            }
            val budget = ActiveBudget(execution.runTimeoutMs)
            val context = ScreenLease(execution.pauseExpiryMs) { parked ->
                budget.pause()
                lease.whileReleased(parked)
                budget.resume()
            }
            return coroutineScope {
                val running = async {
                    withContext(context) {
                        control.running()
                        block()
                    }
                }
                val deadline = launch {
                    budget.watch { running.cancel(ActiveBudgetExpired()) }
                }
                try {
                    ScheduledRun.Finished(running.await())
                } finally {
                    deadline.cancel()
                }
            }
        } catch (abort: QueueAborted) {
            return abort.outcome
        } catch (_: PauseExpired) {
            return ScheduledRun.PauseTimedOut
        } catch (_: ActiveBudgetExpired) {
            return ScheduledRun.RunTimedOut
        } finally {
            lease.release()
        }
    }

    private inner class Lease(
        private val queueTimeoutMs: Long,
        private val resumeTimeoutMs: Long,
        private val needsScreen: Boolean,
    ) {
        private var ticket: Ticket? = null

        /**
         * @param resuming the run already acted and is coming back from a pause. It must wait for
         *   the screen (bounded by the pause expiry) rather than be reported as never having started.
         */
        suspend fun acquire(resuming: Boolean = false) {
            currentCoroutineContext().ensureActive()
            if (!needsScreen) return
            val next = Ticket()
            ticket = next
            when (admit(next, resuming || queueTimeoutMs > 0)) {
                Admission.BUSY -> throw QueueAborted(ScheduledRun.UiBusy)
                Admission.FULL -> if (resuming) throw PauseExpired() else throw QueueAborted(ScheduledRun.UiQueueFull)
                Admission.WAIT -> {
                    val timeout = if (resuming) resumeTimeoutMs else queueTimeoutMs
                    val acquired = withTimeoutOrNull(timeout) { next.admitted.await() }
                    if (acquired == null) {
                        if (resuming) throw PauseExpired() else throw QueueAborted(ScheduledRun.UiQueueTimedOut)
                    }
                }
                Admission.READY -> Unit
            }
            currentCoroutineContext().ensureActive()
        }

        suspend fun whileReleased(block: suspend () -> Unit) {
            release()
            block()
            acquire(resuming = true)
        }

        fun release() {
            ticket?.let(this@FlowRunScheduler::release)
            ticket = null
        }
    }

    private inner class ActiveBudget(durationMs: Long) {
        private var remainingMs = durationMs
        private val active = MutableStateFlow<BudgetInterval?>(BudgetInterval(timeSource.markNow(), remainingMs))

        fun pause() {
            val interval = checkNotNull(active.value)
            active.value = null
            remainingMs = interval.millis - interval.started.elapsedNow().inWholeMilliseconds
            if (remainingMs <= 0L) throw ActiveBudgetExpired()
        }

        fun resume() {
            active.value = BudgetInterval(timeSource.markNow(), remainingMs)
        }

        suspend fun watch(expire: () -> Unit) {
            active.collectLatest { interval ->
                if (interval != null) {
                    delay((interval.millis - interval.started.elapsedNow().inWholeMilliseconds).coerceAtLeast(0))
                    if (active.value === interval) expire()
                }
            }
        }
    }

    private data class BudgetInterval(val started: TimeMark, val millis: Long)
    private class ActiveBudgetExpired : CancellationException()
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
