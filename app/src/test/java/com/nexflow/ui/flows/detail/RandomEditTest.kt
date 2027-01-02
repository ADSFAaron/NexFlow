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
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.BlockStructure
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.toFlowJson
import com.nexflow.data.MenuOption
import com.nexflow.data.canDelete
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.menuOptions
import com.nexflow.data.offersStep
import com.nexflow.data.repository.FlowRepositoryImpl
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.random.Random

/**
 * What the editor lets a person do, in random order, against the real store. Every sequence comes
 * from a seed, which a failure prints with the operations so it can be replayed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class RandomEditTest {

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
    fun `no sequence of edits breaks a block, loses a step or saves something else`() = runBlocking {
        for (seed in 0 until SEEDS) {
            Editing(seed).run()
        }
    }

    private inner class Editing(private val seed: Int) {
        private val random = Random(seed)
        private val id = "flow-$seed"
        private val history = mutableListOf<String>()

        /** The message of every ordinary step that should still be there. */
        private val steps = mutableSetOf<String>()
        private var next = 0
        private lateinit var viewModel: FlowDetailViewModel

        suspend fun run() {
            val draft = Flow(
                id = id, schemaVersion = 2, name = "random", description = "", author = null,
                tags = emptyList(), enabled = false, createdAt = 0L, updatedAt = 0L, triggers = emptyList(),
                triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = emptyList(),
                variables = emptyList(),
            )
            val requirements = FlowCatalog.bundled.requirementsFor(draft.toFlowJson())
            repository.save(draft.copy(metadata = FlowMetadata(requirements, FlowExecution())))
            viewModel = FlowDetailViewModel(
                SavedStateHandle(mapOf("flowId" to id)), repository, mockk(relaxed = true),
                mockk(relaxed = true) { every { runningFlows } returns MutableStateFlow(emptyList()) },
                mockk(relaxed = true), mockk(relaxed = true),
            )
            viewModel.viewModelScope.launch { viewModel.flow.collect {} }
            settle()
            repeat(OPERATIONS) {
                operate()
                check()
            }
            // Joined, not only cancelled: work still on its way back to Main would collide with resetMain().
            viewModel.viewModelScope.coroutineContext.job.cancelAndJoin()
            repository.delete(id)
        }

        private val current: Flow get() = viewModel.flow.value!!
        private val rows: List<Action> get() = current.actions.sortedBy { it.order }

        /** Runs one thing the view model does and waits until the screen shows the result. */
        private suspend fun edit(description: String, operation: () -> Unit) {
            history += description
            val scope = viewModel.viewModelScope.coroutineContext.job
            val before = scope.children.toSet()
            operation()
            (scope.children.toSet() - before).joinAll()
            settle()
        }

        private suspend fun settle() = withTimeout(5_000) {
            while (viewModel.flow.value != repository.getById(id)) delay(1)
        }

        private suspend fun operate() {
            when (random.nextInt(10)) {
                0, 1, 2 -> add()
                3 -> addMenu()
                4 -> delete()
                5, 6 -> drag()
                7 -> editMenu()
                8 -> renameCase()
                else -> add()
            }
        }

        private fun step(type: ActionType): Action {
            val config = if (type == ActionType.TOAST) mapOf("message" to "step ${next++}") else emptyMap()
            if (type == ActionType.TOAST) steps += config.getValue("message")
            return Action("a${seed}_${next++}", type, config, rows.size, true)
        }

        private fun branchRow(): Action? = rows.filter { it.type in BRANCH_ROWS }.randomOrNull(random)

        private suspend fun add() {
            val type = listOf(
                ActionType.TOAST, ActionType.TOAST, ActionType.TOAST, ActionType.IF_BLOCK,
                ActionType.REPEAT_BLOCK, ActionType.ELSE_BLOCK,
            ).random(random)
            if (!current.offersStep(type)) return
            val anchor = if (random.nextBoolean()) branchRow() else null
            val action = step(type)
            edit("add $type after ${anchor?.let(::name)}") {
                if (anchor != null) viewModel.addActionsAfter(anchor.id, listOf(action)) else viewModel.addAction(action)
            }
        }

        private suspend fun addMenu() {
            val anchor = if (random.nextBoolean()) branchRow() else null
            val texts = List(random.nextInt(2, 4)) { "option ${next++}" }
            val menu = Action(
                "a${seed}_${next++}", ActionType.SHOW_MENU,
                mapOf("title" to "menu", "options" to Json.encodeToString(texts)), rows.size, true,
            )
            val block = listOf(menu) + texts.map {
                Action("a${seed}_${next++}", ActionType.MENU_CASE, mapOf("option" to it), 0, true)
            } + Action("a${seed}_${next++}", ActionType.END_MENU, emptyMap(), 0, true)
            edit("add menu after ${anchor?.let(::name)}") {
                if (anchor != null) viewModel.addActionsAfter(anchor.id, block) else viewModel.addActions(block)
            }
        }

        private suspend fun delete() {
            val target = rows.filter { current.canDelete(it.id) }.randomOrNull(random) ?: return
            val before = rows
            var removed = emptyList<Action>()
            edit("delete ${name(target)}") { removed = viewModel.removeAction(target.id) }
            if (random.nextInt(3) == 0) {
                edit("undo") { viewModel.restoreActions(removed) }
                assertEquals(report("undo did not put back what was deleted"), before, rows)
            } else {
                steps -= removed.mapNotNull { it.config["message"] }.toSet()
            }
        }

        /** A finger moving one row, one place at a time, then letting go. */
        private suspend fun drag() {
            if (rows.size < 2) return
            var from = random.nextInt(rows.size)
            val to = random.nextInt(rows.size)
            edit("drag ${name(rows[from])} $from to $to") {
                viewModel.startDrag()
            }
            while (from != to) {
                val step = if (to > from) from + 1 else from - 1
                edit("  move $from $step") { viewModel.reorderActions(from, step) }
                from = step
            }
            edit("drop") { viewModel.finishDrag() }
        }

        private suspend fun editMenu() {
            val menu = rows.filter { it.type == ActionType.SHOW_MENU }.randomOrNull(random) ?: return
            val kept = menu.menuOptions().mapIndexed { i, text -> MenuOption(text, i) }
                .filter { random.nextInt(4) != 0 }
            val added = List(random.nextInt(0, 2)) { MenuOption("option ${next++}", null) }
            val options = (kept + added).shuffled(random)
            if (options.size < 2) return
            val gone = stepsUnder(menu) - stepsUnder(menu, options.mapNotNull { it.origin }.toSet())
            edit("menu ${name(menu)} becomes ${options.map { it.origin ?: "new" }}") {
                viewModel.syncMenuBlock(menu.id, "menu", options)
            }
            steps -= gone
        }

        /** The messages inside the branches of [menu], or only of the options at [only]. */
        private fun stepsUnder(menu: Action, only: Set<Int>? = null): Set<String> {
            val sorted = rows
            val blocks = BlockStructure.of(sorted.map { it.type.name })
            val at = sorted.indexOfFirst { it.id == menu.id }
            val end = blocks.endOf(at) ?: return emptySet()
            val cases = blocks.dividersOf(at)
            val options = menu.menuOptions()
            return cases.flatMapIndexed { i, start ->
                val option = options.indexOf(sorted[start].config["option"])
                if (only != null && option !in only) emptyList()
                else sorted.subList(start, cases.getOrNull(i + 1) ?: end).mapNotNull { it.config["message"] }
            }.toSet()
        }

        private suspend fun renameCase() {
            val case = rows.filter { it.type == ActionType.MENU_CASE }.randomOrNull(random) ?: return
            val renamed = case.withTextFields(mapOf("option" to "option ${next++}"))
            edit("rename ${name(case)}") { viewModel.updateAction(renamed) }
        }

        private fun check() {
            val sorted = rows
            val blocks = BlockStructure.of(sorted.map { it.type.name })
            assertTrue(report("blocks are broken: ${blocks.problems}"), blocks.problems.isEmpty())
            assertEquals(report("order"), sorted.indices.toList(), sorted.map { it.order })
            assertEquals(report("duplicate ids"), sorted.size, sorted.map { it.id }.toSet().size)
            assertEquals(report("steps"), steps.sorted(), sorted.mapNotNull { it.config["message"] }.sorted())
            sorted.forEachIndexed { i, action ->
                if (action.type != ActionType.SHOW_MENU) return@forEachIndexed
                assertEquals(
                    report("a menu's options and branches disagree at row $i"),
                    action.menuOptions().sorted(),
                    blocks.dividersOf(i).map { sorted[it].config["option"].orEmpty() }.sorted(),
                )
            }
        }

        private fun name(action: Action) = action.config["message"] ?: action.config["option"] ?: action.type.name

        private fun report(what: String) =
            "seed $seed: $what\n${history.joinToString("\n")}\nnow: ${rows.joinToString { name(it) }}"
    }

    private companion object {
        const val SEEDS = 75
        const val OPERATIONS = 25
        val BRANCH_ROWS = setOf(
            ActionType.IF_BLOCK, ActionType.ELSE_BLOCK, ActionType.REPEAT_BLOCK, ActionType.MENU_CASE,
        )
    }
}
