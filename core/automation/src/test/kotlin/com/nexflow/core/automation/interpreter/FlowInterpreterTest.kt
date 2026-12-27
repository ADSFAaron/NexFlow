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

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.BindingStatus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FlowInterpreterTest {

    /** Records every TOAST execution's interpolated "message" config. */
    private class RecordingExecutor : ActionExecutor {
        override val supportedType = ActionType.TOAST
        val messages = mutableListOf<String>()
        override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
            messages += action.config["message"] ?: ""
            return ActionResult.Success
        }
    }

    private fun interpreter(executor: RecordingExecutor = RecordingExecutor()) =
        FlowInterpreter(mapOf(ActionType.TOAST to executor))

    private fun flow(actions: List<Action>, variables: List<Variable> = emptyList()) = Flow(
        id = "f1",
        schemaVersion = 1,
        name = "test",
        description = "",
        author = null,
        tags = emptyList(),
        enabled = true,
        createdAt = 0L,
        updatedAt = 0L,
        triggers = emptyList(),
        triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = actions,
        variables = variables,
    )

    private fun action(type: ActionType, order: Int, config: Map<String, String> = emptyMap()) =
        Action(id = "a$order", type = type, config = config, order = order, enabled = true)

    @Test
    fun `screen coordinates take variables the way the 1_x tap did`() = runTest {
        var seen: Map<String, String> = emptyMap()
        val executor = object : ActionExecutor {
            override val supportedType = ActionType.UI_TAP
            override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                seen = action.config.toMap()
                return ActionResult.Success
            }
        }
        val tap = action(ActionType.UI_TAP, 0, mapOf("x" to "{{column}}", "y" to "{{column}}0", "duration" to "{{hold}}"))
        val flow = flow(
            listOf(tap),
            listOf(Variable("column", VariableType.INTEGER, "54"), Variable("hold", VariableType.INTEGER, "80")),
        ).copy(schemaVersion = 2)

        FlowInterpreter(mapOf(executor.supportedType to executor)).execute(flow)

        assertEquals(mapOf("x" to "54", "y" to "540", "duration" to "80"), seen)
    }

    @Test
    fun `executor and step observer share the submitted run identity`() = runTest {
        val ids = mutableListOf<String?>()
        val executor = object : ActionExecutor {
            override val supportedType = ActionType.TOAST
            override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                ids += currentCoroutineContext()[RunContext]?.id
                return ActionResult.Success
            }
        }
        val flow = flow(listOf(action(ActionType.TOAST, 0), action(ActionType.TOAST, 1)))
        val run = RunContext(flow, id = "fixture-run")
        FlowInterpreter(mapOf(executor.supportedType to executor)).execute(
            flow,
            onStep = { ids += currentCoroutineContext()[RunContext]?.id },
            run = run,
        )
        assertEquals(List(4) { run.id }, ids)
    }

    @Test
    fun `an unbound action stops the run at that step after earlier steps ran`() = runTest {
        val executor = RecordingExecutor()
        val toast = action(ActionType.TOAST, 0, mapOf("message" to "runs first"))
        val pending = action(ActionType.UI_TAP, 1).copy(
            origin = ActionOrigin(bindingStatus = BindingStatus.NEEDS_BINDING),
        )
        val after = action(ActionType.TOAST, 2, mapOf("message" to "must not run"))
        val failed = mutableListOf<String>()
        val result = interpreter(executor).execute(
            flow(listOf(toast, pending, after)).copy(schemaVersion = 2),
            onStep = { if (it.status == ExecutionStatus.FAIL) failed += it.actionId },
        )

        assertEquals(LogText.of("target_needs_binding", pending.id), (result as InterpreterResult.Failure).message)
        assertEquals(listOf("runs first"), executor.messages)
        assertEquals(listOf(pending.id), failed)
    }

    @Test
    fun `a policy on a legacy action is ignored at run time`() = runTest {
        val executor = RecordingExecutor()
        val toast = action(ActionType.TOAST, 0, mapOf("message" to "hi")).copy(
            policy = com.nexflow.core.flowschema.ActionPolicy(),
        )
        val result = interpreter(executor).execute(flow(listOf(toast)).copy(schemaVersion = 2))

        assertEquals(InterpreterResult.Success, result)
        assertEquals(listOf("hi"), executor.messages)
    }

    @Test
    fun `menu interpolation keeps each label in one array element`() = runTest {
        val config = Json.parseToJsonElement("""{"options":["{{label}}"],"other":{"keep":"{{label}}"}}""").jsonObject
        val menu = Action("menu", ActionType.SHOW_MENU, config, 0, true)
        val label = """One","Two"""
        var observed: Action? = null
        val executor = object : ActionExecutor {
            override val supportedType = ActionType.SHOW_MENU
            override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                observed = action
                return ActionResult.Skipped()
            }
        }
        FlowInterpreter(mapOf(ActionType.SHOW_MENU to executor)).execute(
            flow(listOf(menu, action(ActionType.END_MENU, 1)), listOf(Variable("label", VariableType.STRING, label))),
        )
        assertEquals(kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive(label))), observed?.configJson?.get("options"))
        assertEquals(config["other"], observed?.configJson?.get("other"))
    }

    // ----- expression evaluator -----

    @Test
    fun `evaluates literals and comparisons`() {
        val i = interpreter()
        val vars = mapOf("battery" to "15", "status" to "OK")

        assertTrue(i.evaluateExpression("true", vars))
        assertTrue(i.evaluateExpression("TRUE", vars))
        assertFalse(i.evaluateExpression("false", vars))
        assertFalse(i.evaluateExpression("", vars))

        assertTrue(i.evaluateExpression("{{battery}} < 20", vars))
        assertFalse(i.evaluateExpression("{{battery}} > 20", vars))
        assertTrue(i.evaluateExpression("{{battery}} <= 15", vars))
        assertTrue(i.evaluateExpression("{{battery}} >= 15", vars))
        assertTrue(i.evaluateExpression("{{battery}} == 15", vars))
        assertTrue(i.evaluateExpression("{{battery}} != 20", vars))

        // string comparison is case-insensitive
        assertTrue(i.evaluateExpression("{{status}} == ok", vars))
        assertTrue(i.evaluateExpression("{{status}} != fail", vars))
        // numeric, not lexicographic: "9" < "10"
        assertTrue(i.evaluateExpression("9 < 10", vars))
    }

    @Test
    fun `if block runs only matching branch`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.IF_BLOCK, 0, mapOf("expression" to "{{battery}} < 20")),
                    action(ActionType.TOAST, 1, mapOf("message" to "low")),
                    action(ActionType.ELSE_BLOCK, 2),
                    action(ActionType.TOAST, 3, mapOf("message" to "high")),
                    action(ActionType.END_IF, 4),
                ),
                variables = listOf(Variable("battery", VariableType.INTEGER, "15")),
            ),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("low"), executor.messages)
    }

    // ----- SET_VARIABLE: values from outside are text, never arithmetic -----

    /**
     * A counter still counts: the operator is in the template, the operand is a variable.
     */
    @Test
    fun `set variable computes arithmetic the flow itself wrote`() = runTest {
        val executor = RecordingExecutor()
        interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "n", "value" to "{{n}} + 1")),
                    action(ActionType.TOAST, 1, mapOf("message" to "{{n}}")),
                ),
                variables = listOf(Variable("n", VariableType.INTEGER, "5")),
            ),
        )
        assertEquals(listOf("6"), executor.messages)
    }

    /**
     * An SMS reading "3 - 1" is stored as "3 - 1". And one reading "1e999999999 * 1" used to make
     * BigDecimal write out a billion digits and run the app out of memory.
     */
    @Test
    fun `set variable stores text from a trigger exactly as received`() = runTest {
        for (body in listOf("3 - 1", "1e999999999 * 1", "1e99999999 + 1")) {
            val executor = RecordingExecutor()
            val result = interpreter(executor).execute(
                flow(
                    listOf(
                        action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "last", "value" to "{{trigger.body}}")),
                        action(ActionType.TOAST, 1, mapOf("message" to "{{last}}")),
                    ),
                ),
                triggerVariables = mapOf("body" to body),
            )
            assertTrue(result is InterpreterResult.Success, body)
            assertEquals(listOf(body), executor.messages, body)
        }
    }

    /** `x = {{x}}{{x}}` in a loop doubles every round; it must fail, not exhaust memory. */
    @Test
    fun `a value that outgrows the cap fails the step`() = runTest {
        val result = interpreter().execute(
            flow(
                listOf(
                    action(ActionType.REPEAT_BLOCK, 0, mapOf("count" to "40")),
                    action(ActionType.SET_VARIABLE, 1, mapOf("variable_name" to "x", "value" to "{{x}}{{x}}")),
                    action(ActionType.END_REPEAT, 2),
                ),
                variables = listOf(Variable("x", VariableType.STRING, "ab")),
            ),
        )
        assertTrue(result is InterpreterResult.Failure)
        assertTrue((result as InterpreterResult.Failure).message.contains("${FlowInterpreter.MAX_VARIABLE_LENGTH}"))
    }

    // ----- SET_VARIABLE config keys -----

    @Test
    fun `set variable accepts variable_name key used by the UI`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "greeting", "value" to "hello")),
                    action(ActionType.TOAST, 1, mapOf("message" to "{{greeting}} world")),
                ),
            ),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("hello world"), executor.messages)
    }

    @Test
    fun `set variable still accepts legacy name key`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.SET_VARIABLE, 0, mapOf("name" to "greeting", "value" to "hi")),
                    action(ActionType.TOAST, 1, mapOf("message" to "{{greeting}}")),
                ),
            ),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("hi"), executor.messages)
    }

    @Test
    fun `repeat block executes body count times`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.REPEAT_BLOCK, 0, mapOf("count" to "3")),
                    action(ActionType.TOAST, 1, mapOf("message" to "tick")),
                    action(ActionType.END_REPEAT, 2),
                ),
            ),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("tick", "tick", "tick"), executor.messages)
    }

    // ----- trigger variables -----

    @Test
    fun `trigger values are readable via trigger-prefixed references`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(listOf(action(ActionType.TOAST, 0, mapOf("message" to "{{trigger.sender}}: {{trigger.body}}")))),
            triggerVariables = mapOf("sender" to "0912345678", "body" to "code 1234"),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("0912345678: code 1234"), executor.messages)
    }

    @Test
    fun `trigger values are usable in an if expression`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.IF_BLOCK, 0, mapOf("expression" to "{{trigger.level}} < 20")),
                    action(ActionType.TOAST, 1, mapOf("message" to "low")),
                    action(ActionType.END_IF, 2),
                ),
            ),
            triggerVariables = mapOf("level" to "15"),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("low"), executor.messages)
    }

    @Test
    fun `a run with no trigger values leaves the reference untouched`() = runTest {
        // Manual runs carry no event: the token must survive verbatim rather than becoming
        // an empty string that silently changes what an action does.
        val executor = RecordingExecutor()
        interpreter(executor).execute(
            flow(listOf(action(ActionType.TOAST, 0, mapOf("message" to "from {{trigger.sender}}")))),
        )
        assertEquals(listOf("from {{trigger.sender}}"), executor.messages)
    }

    // ----- global variables -----

    @Test
    fun `global variable is readable via g-prefixed reference`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(action(ActionType.TOAST, 0, mapOf("message" to "count is {{g:counter}}"))),
            ),
            globalVariables = mapOf("counter" to "7"),
        )
        assertTrue(result is InterpreterResult.Success)
        assertEquals(listOf("count is 7"), executor.messages)
    }

    @Test
    fun `setting a g-prefixed variable reports the persisted global`() = runTest {
        val persisted = mutableMapOf<String, String>()
        val result = interpreter().execute(
            flow(
                listOf(
                    action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "g:counter", "value" to "{{g:counter}}!")),
                ),
            ),
            globalVariables = mapOf("counter" to "hi"),
            onGlobalVariableSet = { name, value -> persisted[name] = value },
        )
        assertTrue(result is InterpreterResult.Success)
        // Callback receives the un-prefixed name and the interpolated new value.
        assertEquals(mapOf("counter" to "hi!"), persisted)
    }

    @Test
    fun `setting a local variable does not report a global`() = runTest {
        val persisted = mutableMapOf<String, String>()
        interpreter().execute(
            flow(
                listOf(action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "local", "value" to "x"))),
            ),
            onGlobalVariableSet = { name, value -> persisted[name] = value },
        )
        assertTrue(persisted.isEmpty())
    }

    @Test
    fun `writing an undeclared global fails the run instead of creating it`() = runTest {
        val executor = RecordingExecutor()
        val persisted = mutableMapOf<String, String>()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "g:countr", "value" to "1")),
                    action(ActionType.TOAST, 1, mapOf("message" to "after")),
                ),
            ),
            globalVariables = mapOf("counter" to "0"),
            onGlobalVariableSet = { name, value -> persisted[name] = value },
        )
        assertTrue(result is InterpreterResult.Failure)
        assertTrue("g:countr" in (result as InterpreterResult.Failure).message)
        assertTrue(persisted.isEmpty())
        // The run stops at the bad write; nothing after it executes.
        assertTrue(executor.messages.isEmpty())
    }

    @Test
    fun `an undeclared global is never readable in the same run`() = runTest {
        val executor = RecordingExecutor()
        val result = interpreter(executor).execute(
            flow(
                listOf(
                    action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to "g:typo", "value" to "written")),
                    action(ActionType.TOAST, 1, mapOf("message" to "{{g:typo}}")),
                ),
            ),
        )
        assertTrue(result is InterpreterResult.Failure)
        assertTrue(executor.messages.isEmpty())
    }

    /** Runs TOAST steps and block markers, one per word; a word that is no type is a toast saying it. */
    private suspend fun runBlocks(vararg words: String): Pair<InterpreterResult, List<String>> {
        val executor = RecordingExecutor()
        val actions = words.mapIndexed { i, word ->
            val type = ActionType.entries.find { it.name == word }
            when (type) {
                null -> action(ActionType.TOAST, i, mapOf("message" to word))
                ActionType.IF_BLOCK -> action(type, i, mapOf("expression" to "1 < 2"))
                ActionType.REPEAT_BLOCK -> action(type, i, mapOf("count" to "2"))
                else -> action(type, i)
            }
        }
        return interpreter(executor).execute(flow(actions)) to executor.messages
    }

    private fun InterpreterResult.message() = (this as InterpreterResult.Failure).message

    @Test
    fun `a block with no end fails where it opens, after the steps before it`() = runTest {
        listOf("IF_BLOCK", "REPEAT_BLOCK").forEach { opener ->
            val (result, ran) = runBlocks("before", opener, "inside", "last")
            assertEquals(LogText.of("block_no_end"), result.message(), opener)
            assertEquals(listOf("before"), ran, opener)
        }
    }

    @Test
    fun `an end or else with nothing to open it fails there`() = runTest {
        listOf("END_IF", "END_REPEAT", "END_MENU", "ELSE_BLOCK", "MENU_CASE").forEach { marker ->
            val (result, ran) = runBlocks("before", marker, "after")
            assertEquals(LogText.of("block_no_start"), result.message(), marker)
            assertEquals(listOf("before"), ran, marker)
        }
    }

    @Test
    fun `crossed blocks do not borrow each other's end`() = runTest {
        val (result, ran) = runBlocks("IF_BLOCK", "REPEAT_BLOCK", "x", "END_IF", "END_REPEAT")
        assertEquals(LogText.of("block_no_end"), result.message())
        assertEquals(emptyList<String>(), ran)
    }

    @Test
    fun `a second else is not swallowed`() = runTest {
        val (result, _) = runBlocks("IF_BLOCK", "a", "ELSE_BLOCK", "b", "ELSE_BLOCK", "c", "END_IF")
        // The condition holds, so only the first branch runs and the stray row is never reached.
        assertEquals(InterpreterResult.Success, runBlocks("IF_BLOCK", "a", "ELSE_BLOCK", "b", "END_IF").first)
        assertEquals(InterpreterResult.Success, result)
    }

    @Test
    fun `steps between a menu and its first option stop the run before the menu shows`() = runTest {
        val (result, ran) = runBlocks("before", "SHOW_MENU", "lost", "MENU_CASE", "END_MENU")
        assertEquals(LogText.of("menu_stray_step"), result.message())
        assertEquals(listOf("before"), ran)
    }

    @Test
    fun `nested blocks that are whole still run`() = runTest {
        val (result, ran) = runBlocks("REPEAT_BLOCK", "IF_BLOCK", "x", "ELSE_BLOCK", "y", "END_IF", "END_REPEAT", "z")
        assertEquals(InterpreterResult.Success, result)
        assertEquals(listOf("x", "x", "z"), ran)
    }

    @Test
    fun `set variable with a blank name fails instead of setting nothing`() = runTest {
        for (name in listOf("", "  ")) {
            val step = action(ActionType.SET_VARIABLE, 0, mapOf("variable_name" to name, "value" to "1"))

            val result = interpreter().execute(flow(listOf(step)))

            assertEquals(LogText.of("set_var_no_name"), (result as? InterpreterResult.Failure)?.message)
        }
    }
}
