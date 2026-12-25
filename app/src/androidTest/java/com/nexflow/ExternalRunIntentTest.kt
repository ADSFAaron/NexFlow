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
package com.nexflow

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionLog
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.prefs.ServiceEnabledPrefs
import com.nexflow.service.FlowExecutionService
import com.nexflow.shortcut.PinShortcutHelper
import com.nexflow.shortcut.ShortcutApproval
import com.nexflow.shortcut.ShortcutRunActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * Both activities that can be asked to run a flow are exported, so any app on the device can send
 * them an intent. Only an intent NexFlow built itself (a shortcut, carrying its proof) may run.
 *
 * The flow is disabled on purpose: a manual run does not look at the switch, so the switch is
 * not what protects a flow here.
 */
@HiltAndroidTest
class ExternalRunIntentTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var repository: FlowRepository

    private val context: Context = ApplicationProvider.getApplicationContext()

    // A fresh id each time: a run started by one test must not show up in the next.
    private val flowId = "external-run-${UUID.randomUUID()}"
    private var serviceWasEnabled = false

    @Before
    fun setUp() = runBlocking {
        hiltRule.inject()
        // HiltTestApplication skips NexFlowApplication.onCreate, where the app makes these.
        NotificationChannels.create(context)
        serviceWasEnabled = ServiceEnabledPrefs.get(context)
        ServiceEnabledPrefs.set(context, false)
        repository.save(
            Flow(
                id = flowId, schemaVersion = 2, name = "External run", description = "", author = null,
                icon = null, iconColor = null, tags = emptyList(), enabled = false,
                createdAt = 0L, updatedAt = 0L, triggers = emptyList(),
                triggerLogic = TriggerLogic.ANY, conditions = emptyList(),
                actions = listOf(
                    Action("a", ActionType.SET_VARIABLE, mapOf("variable_name" to "x", "value" to "1"), 0, true),
                ),
                variables = emptyList(),
                metadata = FlowMetadata(FlowRequirements("1.8.0", listOf("github", "play"), emptyList()), FlowExecution()),
            ),
        )
    }

    @After
    fun tearDown() = runBlocking {
        repository.delete(flowId)
        ServiceEnabledPrefs.set(context, serviceWasEnabled)
        FlowExecutionService.stop(context)
    }

    private fun runRequest(activity: Class<out Activity>) =
        Intent(context, activity)
            .setAction(FlowExecutionService.ACTION_RUN_FLOW)
            .putExtra(FlowExecutionService.EXTRA_FLOW_ID, flowId)

    private suspend fun logs(): List<ExecutionLog> =
        repository.observeLogsForFlow(flowId).first { it.isNotEmpty() }

    private fun assertDoesNotRun(intent: Intent) = runBlocking {
        ActivityScenario.launch<Activity>(intent).use {
            // Long enough for a run to land in the log; the positive test shows it does.
            delay(1_000)
            assertNull(withTimeoutOrNull(4_000) { logs() })
        }
    }

    @Test
    fun mainActivity_doesNotRunAFlowItIsAskedTo() {
        assertDoesNotRun(runRequest(MainActivity::class.java))
    }

    @Test
    fun shortcutActivity_withoutProof_doesNotRun() {
        assertDoesNotRun(runRequest(ShortcutRunActivity::class.java))
    }

    @Test
    fun shortcutActivity_withAWrongProof_doesNotRun() {
        ShortcutApproval.sign(context, flowId)
        assertDoesNotRun(
            runRequest(ShortcutRunActivity::class.java)
                .putExtra(ShortcutApproval.EXTRA_PROOF, "A".repeat(43)),
        )
    }

    @Test
    fun theIntentAShortcutCarries_runsTheFlow() = runBlocking {
        ActivityScenario.launch<Activity>(PinShortcutHelper.buildIntent(context, flowId)).use {
            assertTrue(withTimeout(30_000) { logs() }.isNotEmpty())
        }
    }
}
