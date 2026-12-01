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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RunControlTest {
    private val execution = FlowExecution(queueTimeoutMs = 5_000, runTimeoutMs = 10_000, pauseExpiryMs = 1_000)

    @Test
    fun `pause releases the screen only at a checkpoint and resume queues behind waiting work`() = runTest {
        val scheduler = FlowRunScheduler()
        val control = RunControl()
        val reachedBoundary = CompletableDeferred<Unit>()
        val finishAnother = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        val first = async {
            scheduler.run(execution, needsScreen = true, control) {
                reachedBoundary.await()
                control.checkpoint()
                order += "resumed"
            }
        }
        runCurrent()
        assertEquals(RunPhase.RUNNING, control.state.value.phase)
        assertTrue(control.requestPause())
        assertEquals(RunPhase.PAUSING, control.state.value.phase)

        val second = async {
            scheduler.run(execution, needsScreen = true) {
                order += "second"
                finishAnother.await()
            }
        }
        runCurrent()
        assertTrue(order.isEmpty())
        assertFalse(control.resume())

        reachedBoundary.complete(Unit)
        runCurrent()
        assertEquals(RunPhase.PAUSED, control.state.value.phase)
        assertEquals(listOf("second"), order)
        val third = async {
            scheduler.run(execution, needsScreen = true) { order += "third" }
        }
        runCurrent()

        assertTrue(control.resume())
        runCurrent()
        assertEquals(RunPhase.QUEUED, control.state.value.phase)
        assertFalse(first.isCompleted)
        finishAnother.complete(Unit)
        first.await()
        second.await()
        third.await()
        assertEquals(listOf("second", "third", "resumed"), order)
    }

    @Test
    fun `expiry ends waiting without acquiring a second lease or executing the next step`() = runTest {
        val scheduler = FlowRunScheduler()
        val control = RunControl()
        val run = async {
            scheduler.run(execution, needsScreen = true, control) {
                control.waitForUser("Confirm the screen")
                error("expired flow continued")
            }
        }
        runCurrent()
        assertEquals(RunControlState(RunPhase.WAITING_USER, "Confirm the screen"), control.state.value)
        assertEquals(ScheduledRun.Finished("available"), scheduler.run(execution, needsScreen = true) { "available" })
        advanceTimeBy(execution.pauseExpiryMs)
        assertEquals(ScheduledRun.PauseTimedOut, run.await())
        control.finish(RunPhase.FAILED, "PAUSE_EXPIRED")
        assertFalse(control.resume())
    }

    @Test
    fun `cancelling a resumed run clears its queued lease`() = runTest {
        val scheduler = FlowRunScheduler()
        val control = RunControl()
        val paused = async {
            scheduler.run(execution, needsScreen = true, control) {
                control.waitForUser("Continue")
                error("cancelled flow continued")
            }
        }
        runCurrent()
        val unblock = CompletableDeferred<Unit>()
        val owner = async { scheduler.run(execution, needsScreen = true) { unblock.await() } }
        runCurrent()
        assertTrue(control.resume())
        runCurrent()
        assertEquals(RunPhase.QUEUED, control.state.value.phase)
        paused.cancelAndJoin()
        control.finish(RunPhase.CANCELLED)
        unblock.complete(Unit)
        owner.await()
        assertEquals(ScheduledRun.Finished(Unit), scheduler.run(execution, needsScreen = true) {})
    }
}
