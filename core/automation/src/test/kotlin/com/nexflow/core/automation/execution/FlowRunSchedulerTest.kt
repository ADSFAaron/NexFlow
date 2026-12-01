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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FlowRunSchedulerTest {
    private val scheduler = FlowRunScheduler()
    private val defaults = FlowExecution()

    @Test
    fun `UI runs are FIFO while background work can overtake the queue`() = runTest {
        val release = CompletableDeferred<Unit>()
        val completed = mutableListOf<String>()
        val first = async {
            scheduler.run(defaults, needsScreen = true) {
                release.await()
                completed += "first"
            }
        }
        runCurrent()
        val second = async { scheduler.run(defaults, needsScreen = true) { completed += "second" } }
        val third = async { scheduler.run(defaults, needsScreen = true) { completed += "third" } }
        runCurrent()

        assertEquals(ScheduledRun.UiBusy, scheduler.run(defaults.copy(queueTimeoutMs = 0), needsScreen = true) {
            error("Busy request ran")
        })
        assertEquals(ScheduledRun.Finished(Unit), scheduler.run(defaults, needsScreen = false) {
            completed += "HTTP"
        })
        assertEquals(listOf("HTTP"), completed)

        release.complete(Unit)
        for (run in listOf(first, second, third)) assertEquals(ScheduledRun.Finished(Unit), run.await())
        assertEquals(listOf("HTTP", "first", "second", "third"), completed)
    }

    @Test
    fun `queue is bounded and cancelled or timed out requests free their places`() = runTest {
        val owner = async { scheduler.run(defaults, needsScreen = true) { awaitCancellation() } }
        runCurrent()

        val timed = async {
            scheduler.run(defaults.copy(queueTimeoutMs = 3), needsScreen = true) { error("Expired request ran") }
        }
        val queued = List(19) {
            async { scheduler.run(defaults, needsScreen = true) { error("Cancelled request ran") } }
        }
        runCurrent()
        assertEquals(ScheduledRun.UiQueueFull, scheduler.run(defaults, needsScreen = true) { error("Overflow ran") })
        assertEquals(ScheduledRun.UiQueueTimedOut, timed.await())

        queued.forEach { it.cancel() }
        runCurrent()
        val next = async { scheduler.run(defaults, needsScreen = true) { "next" } }
        runCurrent()
        owner.cancel()
        assertEquals(ScheduledRun.Finished("next"), next.await())
    }

    @Test
    fun `run deadline starts after admission and lease survives cancellation cleanup`() = runTest {
        val owner = async {
            scheduler.run(defaults.copy(runTimeoutMs = 5), needsScreen = true) {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { delay(10) }
                }
            }
        }
        runCurrent()

        val next = async {
            scheduler.run(defaults.copy(runTimeoutMs = 5), needsScreen = true) {
                delay(4)
                "ok"
            }
        }
        advanceTimeBy(10)
        assertFalse(next.isCompleted)
        assertEquals(ScheduledRun.UiBusy, scheduler.run(defaults.copy(queueTimeoutMs = 0), needsScreen = true) {
            error("Entered before cancelled driver cleaned up")
        })
        assertEquals(ScheduledRun.RunTimedOut, owner.await())
        assertEquals(ScheduledRun.Finished("ok"), next.await())
    }
}
