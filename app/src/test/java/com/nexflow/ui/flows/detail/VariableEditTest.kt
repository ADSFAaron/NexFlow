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
package com.nexflow.ui.flows.detail

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.saveRunAnswers
import com.nexflow.data.toFlowJson
import com.nexflow.ui.globalvars.GlobalVariablesViewModel
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What editing and answering variables writes to the real store. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class VariableEditTest {

    private lateinit var db: NexFlowDatabase
    private lateinit var repository: FlowRepositoryImpl

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        repository = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `renaming a variable renames it in the steps that use it`() = runBlocking {
        val variable = Variable("city", VariableType.STRING, "Kaohsiung")
        save(
            listOf(variable),
            Action("toast", ActionType.TOAST, mapOf("message" to "{{ city }} / {{other}}"), 0, true),
            Action("set", ActionType.SET_VARIABLE, mapOf("variable_name" to "city", "value" to "{{city}}!"), 1, true),
        )
        val viewModel = FlowDetailViewModel(
            SavedStateHandle(mapOf("flowId" to ID)), repository, mockk(relaxed = true),
            mockk(relaxed = true) { every { runningFlows } returns MutableStateFlow(emptyList()) },
            mockk(relaxed = true), mockk(relaxed = true),
        )
        viewModel.viewModelScope.launch { viewModel.flow.collect {} }
        withTimeout(TIMEOUT) { viewModel.flow.filterNotNull().first() }

        viewModel.saveVariable("city", variable.copy(name = "town"))

        val saved = withTimeout(TIMEOUT) {
            var flow = repository.getById(ID)!!
            while (flow.variables.single().name != "town") {
                delay(10)
                flow = repository.getById(ID)!!
            }
            flow
        }
        val steps = saved.actions.sortedBy { it.order }
        assertEquals("{{town}} / {{other}}", steps[0].config["message"])
        assertEquals("town", steps[1].config["variable_name"])
        assertEquals("{{town}}!", steps[1].config["value"])
        // Joined, not only cancelled: work still on its way back to Main would collide with resetMain().
        viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()
    }

    @Test
    fun `a yes-or-no answer typed with a capital is saved`() = runBlocking {
        save(listOf(Variable("on", VariableType.BOOLEAN, "false", askOnRun = true)))

        repository.saveRunAnswers(ID, mapOf("on" to " True "))

        assertEquals("true", repository.getById(ID)!!.variables.single().defaultValue)
    }

    @Test
    fun `renaming a global variable renames it in every flow that uses it`() = runBlocking {
        save(emptyList(), Action("toast", ActionType.TOAST, mapOf("message" to "{{g:home}} {{home}}"), 0, true))
        val untouched = repository.getById(ID)!!.updatedAt
        val viewModel = GlobalVariablesViewModel(mockk(relaxed = true), repository)
        val home = GlobalVariable("home", VariableType.STRING, "", "")

        viewModel.save("home", home.copy(name = "house"))

        val saved = withTimeout(TIMEOUT) {
            repository.observeAll().first { flows -> "house" in flows.single().actions.single().config["message"]!! }
        }.single()
        // The flow's own variable of the same name is another thing, and the list keeps its order.
        assertEquals("{{g:house}} {{home}}", saved.actions.single().config["message"])
        assertEquals(untouched, saved.updatedAt)
        viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()
    }

    private suspend fun save(variables: List<Variable>, vararg actions: Action) {
        val draft = Flow(
            id = ID, schemaVersion = 2, name = "variables", description = "", author = null,
            tags = emptyList(), enabled = false, createdAt = 0L, updatedAt = 0L, triggers = emptyList(),
            triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = actions.toList(),
            variables = variables,
        )
        val requirements = FlowCatalog.bundled.requirementsFor(draft.toFlowJson())
        repository.save(draft.copy(metadata = FlowMetadata(requirements, FlowExecution())))
    }

    private companion object {
        const val ID = "flow"
        const val TIMEOUT = 5_000L
    }
}
