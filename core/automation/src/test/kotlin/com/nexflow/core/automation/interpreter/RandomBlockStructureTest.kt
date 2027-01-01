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
package com.nexflow.core.automation.interpreter

import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.function.ThrowingSupplier
import java.time.Duration
import kotlin.random.Random

/**
 * Block shapes nobody would think to write by hand. Every case comes from a seed, which a failure
 * prints together with the steps, so it can be replayed.
 */
class RandomBlockStructureTest {

    private sealed interface Node {
        data class Step(val name: String) : Node
        data class If(val holds: Boolean, val then: List<Node>, val otherwise: List<Node>?) : Node
        data class Repeat(val count: Int, val body: List<Node>) : Node
        data class Menu(val branches: List<List<Node>>, val chosen: Int) : Node
    }

    @Test
    fun `a well formed flow runs exactly the steps its shape says`() {
        repeat(CASES) { seed ->
            val built = Built(Random(seed))

            val run = run(built.actions, built.choices, "seed $seed")

            assertEquals(InterpreterResult.Success, run.result) { "seed $seed: ${describe(built.actions)}" }
            assertEquals(built.expected, run.ran) { "seed $seed: ${describe(built.actions)}" }
        }
    }

    @Test
    fun `a damaged flow still ends, and says why when it fails`() {
        repeat(CASES) { seed ->
            val random = Random(seed)
            val built = Built(random)
            val damaged = damage(built.actions, random)

            val run = run(damaged, built.choices, "seed $seed")

            val failure = run.result as? InterpreterResult.Failure ?: return@repeat
            assertTrue(failure.message.isNotBlank()) { "seed $seed: ${describe(damaged)}" }
            assertTrue(run.unexplained.isEmpty()) { "seed $seed: ${run.unexplained} in ${describe(damaged)}" }
        }
    }

    private class Run(val result: InterpreterResult, val ran: List<String>, val unexplained: List<ActionType>)

    private fun run(actions: List<Action>, choices: Map<String, String>, label: String): Run {
        val ran = mutableListOf<String>()
        val unexplained = mutableListOf<ActionType>()
        val toast = object : ActionExecutor {
            override val supportedType = ActionType.TOAST
            override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                ran += action.config["message"].orEmpty()
                return ActionResult.Success
            }
        }
        val menu = object : ActionExecutor {
            override val supportedType = ActionType.SHOW_MENU
            override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                variables["__menu_choice__"] = choices[action.id].orEmpty()
                return ActionResult.Success
            }
        }
        val flow = Flow(
            id = "f", schemaVersion = 2, name = "random", description = "", author = null,
            tags = emptyList(), enabled = true, createdAt = 0L, updatedAt = 0L, triggers = emptyList(),
            triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = actions, variables = emptyList(),
        )
        val execution = ThrowingSupplier {
            runBlocking {
                FlowInterpreter(mapOf(ActionType.TOAST to toast, ActionType.SHOW_MENU to menu)).execute(
                    flow,
                    onStep = {
                        if (it.status == ExecutionStatus.FAIL && it.errorMessage.isNullOrBlank()) unexplained += it.actionType
                    },
                )
            }
        }
        val result = assertTimeoutPreemptively(Duration.ofSeconds(5), execution) {
            "$label did not finish: ${describe(actions)}"
        }
        return Run(result, ran, unexplained)
    }

    /** A random tree, flattened to actions, with the steps a correct run goes through. */
    private class Built(private val random: Random) {
        val actions = mutableListOf<Action>()
        val choices = mutableMapOf<String, String>()
        val expected = mutableListOf<String>()
        private var next = 0

        init {
            val tree = block(depth = 0)
            tree.forEach(::flatten)
            tree.forEach(::expect)
        }

        private fun block(depth: Int): List<Node> = List(random.nextInt(0, 4)) {
            when (if (depth >= MAX_DEPTH) 0 else random.nextInt(6)) {
                3 -> Node.If(
                    random.nextBoolean(),
                    block(depth + 1),
                    if (random.nextBoolean()) block(depth + 1) else null,
                )
                4 -> Node.Repeat(random.nextInt(0, 3), block(depth + 1))
                5 -> {
                    val branches = List(random.nextInt(1, 4)) { block(depth + 1) }
                    Node.Menu(branches, random.nextInt(branches.size))
                }
                else -> Node.Step("step ${next++}")
            }
        }

        private fun flatten(node: Node) {
            when (node) {
                is Node.Step -> add(ActionType.TOAST, "message" to node.name)
                is Node.If -> {
                    add(ActionType.IF_BLOCK, "expression" to if (node.holds) "1 == 1" else "1 == 2")
                    node.then.forEach(::flatten)
                    node.otherwise?.let { otherwise ->
                        add(ActionType.ELSE_BLOCK)
                        otherwise.forEach(::flatten)
                    }
                    add(ActionType.END_IF)
                }
                is Node.Repeat -> {
                    add(ActionType.REPEAT_BLOCK, "count" to node.count.toString())
                    node.body.forEach(::flatten)
                    add(ActionType.END_REPEAT)
                }
                is Node.Menu -> {
                    val menu = add(ActionType.SHOW_MENU)
                    choices[menu] = "option ${node.chosen}"
                    node.branches.forEachIndexed { i, branch ->
                        add(ActionType.MENU_CASE, "option" to "option $i")
                        branch.forEach(::flatten)
                    }
                    add(ActionType.END_MENU)
                }
            }
        }

        private fun expect(node: Node) {
            when (node) {
                is Node.Step -> expected += node.name
                is Node.If -> (if (node.holds) node.then else node.otherwise.orEmpty()).forEach(::expect)
                is Node.Repeat -> repeat(node.count) { node.body.forEach(::expect) }
                is Node.Menu -> node.branches[node.chosen].forEach(::expect)
            }
        }

        private fun add(type: ActionType, vararg config: Pair<String, String>): String {
            val id = "a${actions.size}"
            actions += Action(id = id, type = type, config = config.toMap(), order = actions.size, enabled = true)
            return id
        }
    }

    /** What deleting, dragging, hand-editing and importing can do to a list of steps. */
    private fun damage(actions: List<Action>, random: Random): List<Action> {
        val result = actions.toMutableList()
        repeat(random.nextInt(1, 5)) { turn ->
            val at = if (result.isEmpty()) 0 else random.nextInt(result.size)
            when (random.nextInt(if (result.isEmpty()) 1 else 5)) {
                0 -> result.add(
                    at,
                    Action("x$turn", MARKERS.random(random), mapOf("count" to GARBAGE.random(random)), turn, true),
                )
                1 -> result.removeAt(at)
                2 -> result.add(random.nextInt(result.size), result.removeAt(at))
                3 -> result[at] = result[at].copy(enabled = false)
                else -> result[at] = result[at].withTextFields(
                    mapOf("expression" to GARBAGE.random(random), "count" to GARBAGE.random(random)),
                )
            }
        }
        return result.mapIndexed { i, action -> action.copy(order = i) }
    }

    private fun describe(actions: List<Action>) =
        actions.joinToString { if (it.enabled) it.type.name else "(${it.type.name})" }

    private companion object {
        const val CASES = 1_000
        const val MAX_DEPTH = 3
        val MARKERS = listOf(
            ActionType.IF_BLOCK, ActionType.ELSE_BLOCK, ActionType.END_IF, ActionType.REPEAT_BLOCK,
            ActionType.END_REPEAT, ActionType.SHOW_MENU, ActionType.MENU_CASE, ActionType.END_MENU,
        )

        // No large counts: a repeat is capped at 10 000, but nested ones multiply.
        val GARBAGE = listOf("", "-1", "abc", "2", "{{nope}}", "((", "1 ==", "\u0000", "==", "3 > \"x\"")
    }
}
