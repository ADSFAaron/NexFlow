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
package com.nexflow.core.automation.ui

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.FlowRunScheduler
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.core.automation.execution.ScheduledRun
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.interpreter.InterpreterResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.QueryProperty
import com.nexflow.core.flowschema.QuerySource
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.ScrollDirection
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextOperation
import com.nexflow.core.flowschema.TextTransformConfig
import com.nexflow.core.flowschema.UiAssertConfig
import com.nexflow.core.flowschema.UiLongPressConfig
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiQueryConfig
import com.nexflow.core.flowschema.UiWaitConfig
import com.nexflow.core.flowschema.UiScrollToConfig
import com.nexflow.core.flowschema.UiSetCheckedConfig
import com.nexflow.core.flowschema.UiWaitForUserConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TypedUiStepsTest {
    private val app = "com.nexflow.fixture"
    private val target = TargetSpec(Locator.Node(app, resourceId = "price"))
    private val present = UiPredicate.TargetPresent(target)

    @Test
    fun `exists commits false only when the target is known absent`() = runTest {
        val driver = TestDriver(listOf(screen(0)))
        val query = action(
            ActionType.UI_QUERY,
            Json.encodeToJsonElement(UiQueryConfig(QueryProperty.EXISTS, QuerySource.NODE, "exists", "status", target)),
        )
        val flow = flow(listOf(query, observe()), listOf(
            Variable("exists", VariableType.BOOLEAN, "true"),
            Variable("status", VariableType.STRING, "old"),
        ))
        val values = mutableMapOf<String, String>()
        val reader = NodeReadExecutor(ActionType.UI_QUERY, driver)
        val result = FlowInterpreter(mapOf(reader.supportedType to reader, ActionType.TOAST to collectInto(values)))
            .execute(flow)
        assertEquals(InterpreterResult.Success, result)
        assertEquals(mapOf("exists" to "false", "status" to "NOT_FOUND"), values)
        assertEquals(1, driver.observations)
    }

    @Test
    fun `an ambiguous read invalidates its output without overwriting the global`() = runTest {
        val driver = TestDriver(listOf(screen(2)))
        val query = action(
            ActionType.UI_QUERY,
            Json.encodeToJsonElement(UiQueryConfig(QueryProperty.EXISTS, QuerySource.NODE, "g:exists", "g:status", target)),
        )
        val flow = flow(listOf(query), emptyList())
        val run = RunContext(flow)
        val written = mutableMapOf<String, String>()
        val result = FlowInterpreter(mapOf(ActionType.UI_QUERY to NodeReadExecutor(ActionType.UI_QUERY, driver))).execute(
            flow,
            globalVariables = mapOf("exists" to "true", "status" to "old"),
            globalVariableTypes = mapOf("exists" to VariableType.BOOLEAN, "status" to VariableType.STRING),
            onGlobalVariableSet = { name, value -> written[name] = value },
            run = run,
        )
        assertEquals(InterpreterResult.Failure(LogText.of("ui_read_failed", "AMBIGUOUS")), result)
        assertTrue(run.outputs.isUnavailable("g:exists"))
        assertEquals(mapOf("status" to "AMBIGUOUS"), written)
    }

    @Test
    fun `assert samples once while wait requires continuous matching samples`() = runTest {
        val observed = listOf(screen(1), UiResult.Failed(UiFailure.SERVICE_DISCONNECTED), screen(1), screen(1), screen(1))
        val policy = ActionPolicy(preconditions = listOf(present), timeoutMs = 600, stableMs = 200)
        val driver = TestDriver(observed)
        val wait = action(ActionType.UI_WAIT, Json.encodeToJsonElement(UiWaitConfig()), policy)
        val result = FlowInterpreter(mapOf(ActionType.UI_WAIT to NodeReadExecutor(ActionType.UI_WAIT, driver, testScheduler.timeSource)))
            .execute(flow(listOf(wait), emptyList()))
        assertEquals(InterpreterResult.Success, result)
        assertEquals(5, driver.observations)

        val assertion = action(ActionType.UI_ASSERT, Json.encodeToJsonElement(UiAssertConfig), policy.copy(stableMs = 0))
        val failed = TestDriver(listOf(screen(0), screen(1)))
        assertEquals(
            InterpreterResult.Failure(LogText.of("ui_read_failed", "ASSERTION_FAILED")),
            FlowInterpreter(mapOf(ActionType.UI_ASSERT to NodeReadExecutor(ActionType.UI_ASSERT, failed)))
                .execute(flow(listOf(assertion), emptyList())),
        )
        assertEquals(1, failed.observations)
    }

    @Test
    fun `unavailable screen never satisfies an expected false wait`() = runTest {
        val driver = TestDriver(listOf(UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)))
        val wait = action(
            ActionType.UI_WAIT,
            Json.encodeToJsonElement(UiWaitConfig(expectedResult = false)),
            ActionPolicy(preconditions = listOf(present), timeoutMs = 300, stableMs = 0),
        )
        val result = FlowInterpreter(mapOf(ActionType.UI_WAIT to NodeReadExecutor(ActionType.UI_WAIT, driver, testScheduler.timeSource)))
            .execute(flow(listOf(wait), emptyList()))
        assertEquals(InterpreterResult.Failure(LogText.of("ui_read_timeout", "?", "SERVICE_DISCONNECTED")), result)
    }

    @Test
    fun `a wait that times out names the app that was in front instead`() = runTest {
        val driver = TestDriver(listOf(UiResult.Failed(UiFailure.WRONG_WINDOW)), foreground = "com.other.app")
        val wait = action(
            ActionType.UI_WAIT,
            Json.encodeToJsonElement(UiWaitConfig()),
            ActionPolicy(preconditions = listOf(present), timeoutMs = 300, stableMs = 0),
        )
        val result = FlowInterpreter(mapOf(ActionType.UI_WAIT to NodeReadExecutor(ActionType.UI_WAIT, driver, testScheduler.timeSource)))
            .execute(flow(listOf(wait), emptyList()))
        assertEquals(InterpreterResult.Failure(LogText.of("ui_read_timeout", "com.other.app", "WRONG_WINDOW")), result)
    }

    @Test
    fun `a wait on the right app that never sees its target says the screen was read`() = runTest {
        val driver = TestDriver(listOf(screen(0)), foreground = app)
        val wait = action(
            ActionType.UI_WAIT,
            Json.encodeToJsonElement(UiWaitConfig()),
            ActionPolicy(preconditions = listOf(present), timeoutMs = 300, stableMs = 0),
        )
        val result = FlowInterpreter(mapOf(ActionType.UI_WAIT to NodeReadExecutor(ActionType.UI_WAIT, driver, testScheduler.timeSource)))
            .execute(flow(listOf(wait), emptyList()))
        assertEquals(InterpreterResult.Failure(LogText.of("ui_read_timeout", app, "NOT_MET")), result)
    }

    @Test
    fun `parse number preserves exact digits and scale and rejects a price range`() = runTest {
        val config = TextTransformConfig(
            "{{raw}}", TextOperation.PARSE_NUMBER, "price",
            decimalSeparator = ".", groupingSeparator = ",", prefix = "NT$ ",
        )
        val transform = action(ActionType.TEXT_TRANSFORM, Json.encodeToJsonElement(config))
        fun document(input: String) = flow(listOf(transform, observe()), listOf(
            Variable("raw", VariableType.STRING, input),
            Variable("price", VariableType.DECIMAL, "-1"),
        ))
        val values = mutableMapOf<String, String>()
        val interpreter = FlowInterpreter(mapOf(ActionType.TOAST to collectInto(values)))
        assertEquals(InterpreterResult.Success, interpreter.execute(document("NT$ 9,007,199,254,740,993.0100")))
        assertEquals("9007199254740993.0100", values["price"])

        val invalid = document("NT$ 100–200")
        val run = RunContext(invalid)
        values.clear()
        assertEquals(
            InterpreterResult.Failure(LogText.of("text_transform_failed", "INVALID_INPUT")),
            interpreter.execute(invalid, run = run),
        )
        assertTrue(run.outputs.isUnavailable("price"))
        assertTrue(values.isEmpty())
    }

    @Test
    fun `replace treats a literal pattern as text while interpolating only the input`() = runTest {
        val action = action(ActionType.TEXT_TRANSFORM, Json.encodeToJsonElement(
            TextTransformConfig("{{raw}}", TextOperation.REPLACE_LITERAL, "result", "{{pattern}}", "Literal"),
        ))
        val flow = flow(listOf(action, observe()), listOf(
            Variable("raw", VariableType.STRING, "{{pattern}}"),
            Variable("pattern", VariableType.STRING, "not the pattern"),
            Variable("result", VariableType.STRING, ""),
        ))
        val values = mutableMapOf<String, String>()
        val result = FlowInterpreter(mapOf(ActionType.TOAST to collectInto(values))).execute(flow)
        assertEquals(InterpreterResult.Success, result)
        assertEquals("Literal", values["result"])
    }

    @Test
    fun `an empty find fails the step instead of looping forever`() = runTest {
        val action = action(ActionType.TEXT_TRANSFORM, Json.encodeToJsonElement(
            TextTransformConfig("abc", TextOperation.REPLACE_LITERAL, "result", "", ""),
        ))
        val flow = flow(listOf(action), listOf(Variable("result", VariableType.STRING, "")))
        val result = FlowInterpreter(emptyMap()).execute(flow)
        assertEquals(InterpreterResult.Failure(LogText.of("text_transform_failed", "CONFIG")), result)
    }

    @Test
    fun `scroll ignores matches outside the container and stops when a target becomes visible inside`() = runTest {
        val driver = TestDriver(listOf(scrollScreen("old"), scrollScreen("price")), UiResult.Available(Unit))
        val result = FlowInterpreter(mapOf(ActionType.UI_SCROLL_TO to NodeScrollExecutor(driver)))
            .execute(flow(listOf(scrollStep()), emptyList()))
        assertEquals(InterpreterResult.Success, result)
        assertEquals(listOf(NodeCommand.Scroll(ScrollDirection.DOWN)), driver.commands)
    }

    @Test
    fun `scroll stops at a known boundary or when the visible container does not change`() = runTest {
        val boundary = TestDriver(listOf(scrollScreen("old")), UiResult.Failed(UiFailure.SCROLL_BOUNDARY))
        val unchanged = TestDriver(listOf(scrollScreen("old")), UiResult.Available(Unit))
        for ((driver, reason) in listOf(boundary to "SCROLL_BOUNDARY", unchanged to "SCROLL_NO_PROGRESS")) {
            val result = FlowInterpreter(mapOf(ActionType.UI_SCROLL_TO to NodeScrollExecutor(driver)))
                .execute(flow(listOf(scrollStep()), emptyList()))
            assertEquals(InterpreterResult.Failure(LogText.of("ui_node_change_failed", reason)), result)
            assertEquals(1, driver.commands.size)
        }
    }

    @Test
    fun `node write refreshes pre-dispatch stale evidence and performs only one accepted change`() = runTest {
        var checked = false
        var calls = 0
        var dispatched = 0
        val driver = object : UiNodeDriver {
            override suspend fun observe(packageName: String): UiResult<ScreenSnapshot> {
                val original = (screen(1) as UiResult.Available).value
                return UiResult.Available(original.copy(nodes = original.nodes.map { it.copy(checked = checked) }))
            }

            override suspend fun perform(
                snapshot: ScreenSnapshot, target: TargetSpec, command: NodeCommand,
                acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean, onDispatchStarted: () -> Unit,
            ): UiResult<Unit> {
                if (++calls == 1) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
                assertEquals(NodeCommand.ToggleChecked, command)
                onDispatchStarted()
                dispatched++
                checked = true
                return UiResult.Available(Unit)
            }

            override suspend fun tap(
                snapshot: ScreenSnapshot, target: TargetSpec, allowClickableAncestor: Boolean,
                acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean, onDispatchStarted: () -> Unit,
            ): UiResult<TapDispatch> = error("Only the typed state change should dispatch")
        }
        val set = action(ActionType.UI_SET_CHECKED,
            Json.encodeToJsonElement(UiSetCheckedConfig(true, target)), ActionPolicy(stableMs = 0))
        val step = NodeMutationExecutor(ActionType.UI_SET_CHECKED, driver, testScheduler.timeSource)
        val result = FlowInterpreter(mapOf(ActionType.UI_SET_CHECKED to step)).execute(flow(listOf(set), emptyList()))
        assertEquals(InterpreterResult.Success, result)
        assertEquals(2, calls)
        assertEquals(1, dispatched)
    }

    @Test
    fun `a switch that is present but not yet usable is looked at again and toggled once`() = runTest {
        var calls = 0
        var dispatched = 0
        var checked = false
        val driver = object : UiNodeDriver {
            override suspend fun observe(packageName: String): UiResult<ScreenSnapshot> {
                val original = (screen(1) as UiResult.Available).value
                return UiResult.Available(original.copy(nodes = original.nodes.map { it.copy(checked = checked) }))
            }

            override suspend fun perform(
                snapshot: ScreenSnapshot, target: TargetSpec, command: NodeCommand,
                acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean, onDispatchStarted: () -> Unit,
            ): UiResult<Unit> {
                // Present, but disabled for the first two looks: nothing is sent to Android.
                if (++calls <= 2) return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
                onDispatchStarted()
                dispatched++
                checked = true
                return UiResult.Available(Unit)
            }

            override suspend fun tap(
                snapshot: ScreenSnapshot, target: TargetSpec, allowClickableAncestor: Boolean,
                acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean, onDispatchStarted: () -> Unit,
            ): UiResult<TapDispatch> = error("Only the typed state change should dispatch")
        }
        val set = action(ActionType.UI_SET_CHECKED,
            Json.encodeToJsonElement(UiSetCheckedConfig(true, target)), ActionPolicy(stableMs = 0))
        val step = NodeMutationExecutor(ActionType.UI_SET_CHECKED, driver, testScheduler.timeSource)
        assertEquals(InterpreterResult.Success,
            FlowInterpreter(mapOf(ActionType.UI_SET_CHECKED to step)).execute(flow(listOf(set), emptyList())))
        assertEquals(3, calls)
        assertEquals(1, dispatched)
    }

    @Test
    fun `a long press waits for its element to become usable, and says why if it never does`() = runTest {
        val bounds = UiBounds(0, 0, 100, 100)
        fun pressing(usableAfter: Int) = object : UiNodeDriver {
            var looks = 0
            var gestures = 0

            override suspend fun observe(packageName: String): UiResult<ScreenSnapshot> {
                val usable = ++looks > usableAfter
                return UiResult.Available(ScreenSnapshot(
                    ScreenIdentity(1, 0, 1, app, 0, 0, bounds, bounds, bounds), 0,
                    listOf(UiNode(listOf(0), "price", "x", null, null, bounds, true, usable, false, null)),
                ))
            }

            override suspend fun gesture(
                snapshot: ScreenSnapshot, guard: TargetSpec, strokes: List<DisplayStroke>,
                acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean, onDispatchStarted: () -> Unit,
            ): UiResult<Unit> {
                onDispatchStarted()
                gestures++
                return UiResult.Available(Unit)
            }

            override suspend fun tap(
                snapshot: ScreenSnapshot, target: TargetSpec, allowClickableAncestor: Boolean,
                acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean, onDispatchStarted: () -> Unit,
            ): UiResult<TapDispatch> = error("Only the gesture should dispatch")
        }
        val press = action(ActionType.UI_LONG_PRESS, Json.encodeToJsonElement(UiLongPressConfig(target)), ActionPolicy())
        suspend fun run(driver: UiNodeDriver) = FlowInterpreter(
            mapOf(ActionType.UI_LONG_PRESS to UiGestureExecutor(ActionType.UI_LONG_PRESS, driver)),
        ).execute(flow(listOf(press), emptyList()))

        val recovers = pressing(usableAfter = 3)
        assertEquals(InterpreterResult.Success, run(recovers))
        // `looks` counts screen reads. The first failed look is followed by one more, to see
        // whether the element is merely scrolled out of view (it is not: it is visible, just not
        // enabled yet), so the fourth read is the third look.
        assertEquals(4, recovers.looks)
        assertEquals(1, recovers.gestures)

        val never = pressing(usableAfter = Int.MAX_VALUE)
        assertEquals(
            InterpreterResult.Failure(LogText.of("ui_node_change_failed", UiFailure.TARGET_NOT_ACTIONABLE)),
            run(never),
        )
        assertEquals(12 + 3, never.looks)
        assertEquals(0, never.gestures)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `user checkpoint releases the screen and validates fresh evidence on resume`() = runTest {
        val step = action(
            ActionType.UI_WAIT_FOR_USER,
            Json.encodeToJsonElement(UiWaitForUserConfig("Ready")),
            ActionPolicy(preconditions = listOf(present), resumePreconditions = listOf(present)),
        )
        val flow = flow(listOf(step), emptyList())
        val execution = requireNotNull(flow.metadata).execution
        val scheduler = FlowRunScheduler(testScheduler.timeSource)

        for (matchesOnResume in listOf(0, 1)) {
            val driver = TestDriver(listOf(screen(1), screen(matchesOnResume)))
            val executor = UiControlExecutor(step.type, driver)
            val run = RunContext(flow)
            val control = requireNotNull(run.control)
            val result = async {
                scheduler.run(execution, needsScreen = true, control = control) {
                    FlowInterpreter(mapOf(step.type to executor))
                        .execute(flow, run = run)
                }
            }

            runCurrent()
            assertEquals(RunPhase.WAITING_USER, control.state.value.phase)
            assertEquals("Ready", control.state.value.reason)
            assertEquals(1, driver.observations)
            assertEquals(ScheduledRun.Finished(Unit), scheduler.run(execution, needsScreen = true) {})
            assertTrue(control.resume())

            val expected = if (matchesOnResume == 1) InterpreterResult.Success else
                InterpreterResult.Failure(LogText.of("ui_node_change_failed", "RESUME_PRECONDITION_FAILED"))
            assertEquals(ScheduledRun.Finished(expected), result.await())
            assertEquals(2, driver.observations)
        }
    }

    @Test
    fun `region assertion needs two verified frames and compares exact pixels`() = runTest {
        val region = Region(0.0, 0.0, 0.5, 0.5)
        val assert = action(ActionType.UI_ASSERT, Json.encodeToJsonElement(UiAssertConfig),
            ActionPolicy(preconditions = listOf(UiPredicate.RegionStable(app, region))))
        for ((pixels, expected) in listOf(
            "same" to InterpreterResult.Success,
            "changed" to InterpreterResult.Failure(LogText.of("ui_read_failed", "ASSERTION_FAILED")),
        )) {
            var reads = 0
            val executor = NodeReadExecutor(ActionType.UI_ASSERT, TestDriver(listOf(screen(1))),
                testScheduler.timeSource, regionReader = UiRegionReader { _, regions ->
                    assertEquals(listOf(region), regions)
                    UiResult.Available(listOf(if (reads++ == 0) "same" else pixels))
                })
            assertEquals(expected, FlowInterpreter(mapOf(ActionType.UI_ASSERT to executor))
                .execute(flow(listOf(assert), emptyList())))
            assertEquals(2, reads)
        }
    }

    @Test
    fun `failed frames and changed window geometry cannot satisfy a negative region wait`() = runTest {
        val original = (screen(1) as UiResult.Available).value
        val rotated = original.copy(identity = original.identity.copy(rotation = 90))
        val driver = TestDriver(listOf(UiResult.Available(original), UiResult.Available(rotated), UiResult.Available(rotated)))
        var reads = 0
        val executor = NodeReadExecutor(ActionType.UI_WAIT, driver, testScheduler.timeSource,
            regionReader = UiRegionReader { _, _ ->
                when (reads++) {
                    0 -> UiResult.Available(listOf("initial"))
                    1 -> UiResult.Available(listOf("different-after-rotation"))
                    2 -> UiResult.Failed(UiFailure.SECURE_SCREEN)
                    else -> UiResult.Available(listOf("different-after-interruption"))
                }
            })
        val wait = action(ActionType.UI_WAIT, Json.encodeToJsonElement(UiWaitConfig(expectedResult = false)),
            ActionPolicy(timeoutMs = 4_500, stableMs = 0,
                preconditions = listOf(UiPredicate.RegionStable(app, Region(0.0, 0.0, 0.5, 0.5)))))
        assertEquals(InterpreterResult.Failure(LogText.of("ui_read_timeout", "?", "NOT_MET")),
            FlowInterpreter(mapOf(ActionType.UI_WAIT to executor)).execute(flow(listOf(wait), emptyList())))
        assertEquals(5, reads)
    }

    @Test
    fun `region wait restarts the stability interval after pixels change`() = runTest {
        val wait = action(ActionType.UI_WAIT, Json.encodeToJsonElement(UiWaitConfig()),
            ActionPolicy(timeoutMs = 6_000, stableMs = 1_500,
                preconditions = listOf(UiPredicate.RegionStable(app, Region(0.0, 0.0, 0.5, 0.5)))))
        var reads = 0
        val executor = NodeReadExecutor(ActionType.UI_WAIT, TestDriver(listOf(screen(1))), testScheduler.timeSource,
            regionReader = UiRegionReader { _, _ -> UiResult.Available(listOf(if (reads++ < 2) "old" else "new")) })
        assertEquals(InterpreterResult.Success,
            FlowInterpreter(mapOf(ActionType.UI_WAIT to executor)).execute(flow(listOf(wait), emptyList())))
        assertEquals(6, reads)
    }

    private fun scrollStep() = action(
        ActionType.UI_SCROLL_TO,
        Json.encodeToJsonElement(UiScrollToConfig(
            ScrollDirection.DOWN, target, TargetSpec(Locator.Node(app, resourceId = "container")),
        )),
    )

    private fun scrollScreen(childId: String): UiResult<ScreenSnapshot> {
        val bounds = UiBounds(0, 0, 100, 100)
        fun node(path: List<Int>, id: String) = UiNode(path, id, id, null, null, bounds, true, true, false, null)
        return UiResult.Available(ScreenSnapshot(
            ScreenIdentity(1, 0, 1, app, 0, 0, bounds), 0,
            listOf(node(listOf(0), "container"), node(listOf(0, 0), childId), node(listOf(1), "price")),
        ))
    }

    private fun observe() = Action("observe", ActionType.TOAST, emptyMap(), 1, true)

    private fun collectInto(output: MutableMap<String, String>) = object : ActionExecutor {
        override val supportedType = ActionType.TOAST
        override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
            output.putAll(variables)
            return ActionResult.Success
        }
    }

    private fun action(
        type: ActionType, config: kotlinx.serialization.json.JsonElement, policy: ActionPolicy? = null,
    ) = Action("test", type, config.jsonObject, 0, true, policy)

    private fun flow(actions: List<Action>, variables: List<Variable>) = Flow(
        "flow", 2, "Fixture", "", null, tags = emptyList(), enabled = false,
        createdAt = 0, updatedAt = 0, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(), actions = actions, variables = variables,
        metadata = FlowMetadata(FlowRequirements("1.8.0", listOf("github"), emptyList()),
            FlowExecution(allowedPackages = listOf(app))),
    )

    private fun screen(matches: Int): UiResult<ScreenSnapshot> {
        val bounds = UiBounds(0, 0, 100, 100)
        val nodes = (0 until matches).map {
            UiNode(listOf(it), "price", "NT$ 100.20", null, null, bounds, true, true, false, null)
        }
        return UiResult.Available(ScreenSnapshot(ScreenIdentity(1, 0, 1, app, 0, 0, bounds), 0, nodes))
    }

    private class TestDriver(
        private val results: List<UiResult<ScreenSnapshot>>,
        private val commandResult: UiResult<Unit>? = null,
        private val foreground: String? = null,
    ) : UiNodeDriver {
        val commands = mutableListOf<NodeCommand>()
        var observations = 0
            private set

        override suspend fun foregroundPackage() = foreground

        override suspend fun observe(packageName: String) = results[minOf(observations++, results.lastIndex)]

        override suspend fun tap(
            snapshot: ScreenSnapshot,
            target: TargetSpec,
            allowClickableAncestor: Boolean,
            acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
            onDispatchStarted: () -> Unit,
        ): UiResult<TapDispatch> = error("These steps cannot dispatch a click")

        override suspend fun perform(
            snapshot: ScreenSnapshot,
            target: TargetSpec,
            command: NodeCommand,
            acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
            onDispatchStarted: () -> Unit,
        ): UiResult<Unit> {
            check(acceptsFreshSnapshot(snapshot))
            assertEquals("container", (target.primary as Locator.Node).resourceId)
            commands += command
            onDispatchStarted()
            return checkNotNull(commandResult)
        }
    }
}
