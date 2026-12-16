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
package com.nexflow.service

import android.util.Log
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionLog
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.ExecutionStep
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.data.store.FlowSecrets
import com.nexflow.data.store.SecretMask
import com.nexflow.data.store.StoreSecrets
import com.nexflow.nfc.NfcBackgroundDispatch
import com.nexflow.trigger.TimeTriggerScheduler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.slot
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** A store flow's secret is the one thing an HTTP failure prints that must not reach the run log. */
class FlowEngineSecretsTest {
    private val token = "sk-live-12345"

    /** Fails the way an HTTP step does: with the URL, which carries the token. */
    private class LeakyExecutor(private val message: String) : ActionExecutor {
        override val supportedType = ActionType.TOAST
        override suspend fun execute(action: Action, variables: MutableMap<String, String>) =
            ActionResult.Failure(message)
    }

    @BeforeEach
    fun mockLog() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
    }

    @AfterEach
    fun unmockLog() = unmockkStatic(Log::class)

    private fun run(mask: SecretMask): Pair<ExecutionLog, List<ExecutionStep>> {
        val repository = mockk<FlowRepository>(relaxed = true)
        val flow = Flow(
            id = "f1", schemaVersion = 1, name = "t", description = "", author = null, tags = emptyList(),
            enabled = true, createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
            conditions = emptyList(),
            actions = listOf(Action("a0", ActionType.TOAST, mapOf("message" to "x"), 0, true)),
            variables = emptyList(),
        )
        coEvery { repository.getById("f1") } returns flow
        val prefs = mockk<android.content.SharedPreferences> { every { getBoolean(any(), any()) } returns false }
        val context = mockk<android.content.Context> { every { getSharedPreferences(any(), any()) } returns prefs }
        val secrets = FlowSecrets(mockk<StoreSecrets> { coEvery { maskFor("f1") } returns mask })
        val engine = FlowEngine(
            repository = repository,
            globalVariableRepository = mockk<GlobalVariableRepository>(relaxed = true),
            triggerHandlerSet = emptySet(),
            actionExecutorSet = setOf(LeakyExecutor("HTTP 401 for https://api.test/v1?key=$token")),
            conditionEvaluatorSet = emptySet(),
            timeTriggerScheduler = mockk<TimeTriggerScheduler>(relaxed = true),
            nfcBackgroundDispatch = mockk<NfcBackgroundDispatch>(relaxed = true),
            context = context,
            flowSecrets = secrets,
        )
        val logged = slot<ExecutionLog>()
        val steps = slot<List<ExecutionStep>>()
        coEvery { repository.saveExecutionLog(capture(logged), capture(steps)) } returns Unit
        kotlinx.coroutines.runBlocking { engine.runNow("f1") }
        return logged.captured to steps.captured
    }

    @Test
    fun `the token never reaches the run summary or its steps`() = runTest {
        val (log, steps) = run(SecretMask(mapOf("key" to token)))

        assertEquals(ExecutionStatus.FAIL, log.status)
        assertFalse(token in log.errorMessage.orEmpty(), "summary: ${log.errorMessage}")
        assertTrue(steps.none { token in it.errorMessage.orEmpty() }, "steps: ${steps.map { it.errorMessage }}")
        assertTrue("key=••••••" in log.errorMessage.orEmpty())
    }

    @Test
    fun `a flow without secrets logs what happened`() = runTest {
        val (log, _) = run(SecretMask.NONE)
        assertTrue(token in log.errorMessage.orEmpty())
    }
}
