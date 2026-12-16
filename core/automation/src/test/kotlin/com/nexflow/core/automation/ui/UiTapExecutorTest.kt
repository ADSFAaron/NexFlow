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
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.interpreter.InterpreterResult
import com.nexflow.core.automation.interpreter.StepReport
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.CoordinateSpace
import com.nexflow.core.flowschema.GesturePoint
import com.nexflow.core.flowschema.SourceGeometry
import com.nexflow.core.flowschema.EvidencePolicy
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiTapConfig
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class UiTapExecutorTest {
    private val app = "com.nexflow.fixture"
    private val bounds = UiBounds(0, 0, 100, 100)
    private val tap = TargetSpec(Locator.Node(app, resourceId = "button"))
    private val counter = TargetSpec(Locator.Node(app, resourceId = "counter"))

    @Test
    fun `a tap with postconditions reports the verified result`() = runTest {
        val driver = FakeDriver(after = UiResult.Available(screen("1")))
        val action = action(policy = ActionPolicy(
            preconditions = listOf(UiPredicate.TextEquals(counter, "0")),
            postconditions = listOf(UiPredicate.TextEquals(counter, "1")),
            stableMs = 0,
        ))
        val steps = mutableListOf<StepReport>()

        assertEquals(InterpreterResult.Success, execute(driver, listOf(action), steps))
        assertEquals(1, driver.dispatches)
        assertEquals(UiTapExecutor.NOTE_VERIFIED, steps.single().note)
        assertEquals(action.id, steps.single().actionId)
    }

    @Test
    fun `a tap without a postcondition reports dispatch`() = runTest {
        val steps = mutableListOf<StepReport>()
        assertEquals(InterpreterResult.Success, execute(FakeDriver(), listOf(action()), steps))
        assertEquals(UiTapExecutor.NOTE_DISPATCHED, steps.single().note)
    }

    @Test
    fun `the fresh snapshot can reject a precondition before dispatch`() = runTest {
        val driver = FakeDriver(fresh = screen("1"))
        val action = action(policy = ActionPolicy(preconditions = listOf(UiPredicate.TextEquals(counter, "0"))))
        val error = execute(driver, listOf(action)) as InterpreterResult.Failure
        assertEquals(LogText.of("ui_tap_failed", UiFailure.PRECONDITION_FAILED), error.message)
        assertEquals(0, driver.dispatches)
    }

    @Test
    fun `tap relocalizes stale evidence before Android receives a request`() = runTest {
        val driver = FakeDriver(staleBefore = true)
        assertEquals(InterpreterResult.Success, execute(driver, listOf(action())))
        assertEquals(2, driver.attempts)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `a target that is present but not yet tappable is looked at again`() = runTest {
        // A wait proves the node exists; the tap also needs it visible, enabled and clickable.
        val driver = FakeDriver(notActionableLooks = 3)
        assertEquals(InterpreterResult.Success, execute(driver, listOf(action())))
        assertEquals(4, driver.attempts)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `a target that never becomes tappable fails with that reason after a bounded wait`() = runTest {
        val driver = FakeDriver(notActionableLooks = Int.MAX_VALUE)
        val error = execute(driver, listOf(action())) as InterpreterResult.Failure
        assertEquals(LogText.of("ui_tap_failed", UiFailure.TARGET_NOT_ACTIONABLE), error.message)
        assertEquals(12, driver.attempts)
        assertEquals(0, driver.dispatches)
    }

    @Test
    fun `a screen that keeps redrawing is looked at again until it holds still`() = runTest {
        // Every content-change event retires the snapshot; a rotating banner can win the race
        // several times over. Seven stale answers outlast the three quick looks of one round.
        val driver = FakeDriver(staleLooks = 7)
        assertEquals(InterpreterResult.Success, execute(driver, listOf(action())))
        assertEquals(8, driver.attempts)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `a screen that never holds still fails as stale after a bounded wait without dispatching`() = runTest {
        val driver = FakeDriver(staleLooks = Int.MAX_VALUE)
        val error = execute(driver, listOf(action())) as InterpreterResult.Failure
        assertEquals(LogText.of("ui_tap_failed", UiFailure.STALE_SNAPSHOT), error.message)
        assertEquals(36, driver.attempts)
        assertEquals(0, driver.dispatches)
    }

    @Test
    fun `a window that is briefly not the active one is looked at again`() = runTest {
        // Raising a web field's keyboard or autofill list takes the active window for a moment.
        val driver = FakeDriver(wrongWindowLooks = 4)
        assertEquals(InterpreterResult.Success, execute(driver, listOf(action())))
        assertEquals(5, driver.attempts)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `tap never retries if Android may have received the request`() = runTest {
        val driver = FakeDriver(staleAfter = true)
        val step = action()
        assertEquals(InterpreterResult.Failure(LogText.of(UiTapExecutor.UNKNOWN_RESULT, step.id)),
            execute(driver, listOf(step)))
        assertEquals(1, driver.attempts)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `a false postcondition fails without repeating the accepted tap`() = runTest {
        val driver = FakeDriver(after = UiResult.Available(screen("0")))
        val action = action(policy = ActionPolicy(
            postconditions = listOf(UiPredicate.TextEquals(counter, "1")),
            timeoutMs = 220,
            stableMs = 0,
        ))
        val error = execute(driver, listOf(action)) as InterpreterResult.Failure
        assertEquals(LogText.of("ui_tap_failed", "POSTCONDITION_FAILED"), error.message)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `an unreadable postcondition is uncertain even when looking for absence`() = runTest {
        val driver = FakeDriver(after = UiResult.Failed(UiFailure.WINDOW_UNAVAILABLE))
        val action = action(policy = ActionPolicy(
            postconditions = listOf(UiPredicate.TargetAbsent(counter)),
            timeoutMs = 220,
            stableMs = 0,
        ))
        val error = execute(driver, listOf(action)) as InterpreterResult.Failure
        assertEquals(LogText.of(UiTapExecutor.UNKNOWN_RESULT, action.id), error.message)
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `an unsupported policy on a later tap fails that step without dispatching it`() = runTest {
        val driver = FakeDriver()
        val steps = mutableListOf<StepReport>()
        val rejected = action(id = "second", policy = ActionPolicy(evidence = EvidencePolicy.ON_FAILURE))
        val error = execute(driver, listOf(action(id = "first"), rejected), steps) as InterpreterResult.Failure
        assertEquals(LogText.of("ui_tap_unsupported", "POLICY"), error.message)
        assertEquals(listOf("first", rejected.id), steps.map { it.actionId })
        // Only the first tap reached Android; the rejected one never dispatched.
        assertEquals(1, driver.dispatches)
    }

    @Test
    fun `point tap maps the recorded geometry once and rejects the wrong orientation`() = runTest {
        val driver = FakeDriver()
        fun at(rotation: Int): Action {
            val location = Locator.Point(app, CoordinateSpace.CONTENT_NORMALIZED, 0.5, 0.25,
                SourceGeometry(100, 100, rotation), tap.primary)
            val config = UiTapConfig(target = TargetSpec(location))
            return action().copy(configJson = Json.encodeToJsonElement(config).jsonObject)
        }
        assertEquals(InterpreterResult.Failure(LogText.of("ui_tap_failed", UiFailure.UNSUPPORTED_LOCATOR)),
            execute(driver, listOf(at(rotation = 90))))
        assertEquals(0, driver.dispatches)
        assertEquals(InterpreterResult.Success, execute(driver, listOf(at(rotation = 0))))
        assertEquals(listOf(DisplayStroke(listOf(GesturePoint(50.0, 25.0)), 0, 50)), driver.gestures)
        assertEquals(1, driver.dispatches)
    }

    private suspend fun execute(
        driver: FakeDriver,
        actions: List<Action>,
        steps: MutableList<StepReport> = mutableListOf(),
    ): InterpreterResult = FlowInterpreter(mapOf(ActionType.UI_TAP to UiTapExecutor(driver)))
        .execute(flow(actions), onStep = { steps.add(it) })

    private fun action(id: String = "tap", policy: ActionPolicy? = null) = Action(
        id = id, type = ActionType.UI_TAP, enabled = true, order = 0,
        configJson = Json.encodeToJsonElement(UiTapConfig(target = tap)).jsonObject,
        policy = policy,
    )

    private fun flow(actions: List<Action>) = Flow(
        id = "flow", schemaVersion = 2, name = "UI tap", description = "", author = null,
        tags = emptyList(), enabled = false, createdAt = 0, updatedAt = 0, triggers = emptyList(),
        triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = actions,
        variables = emptyList(),
        metadata = FlowMetadata(
            requirements = FlowRequirements("1.8.0", listOf("github"), listOf("ui.nodes")),
            execution = FlowExecution(allowedPackages = listOf(app)),
        ),
    )

    private fun screen(value: String) = ScreenSnapshot(
        ScreenIdentity(1, 1, 1, app, 0, 0, bounds, bounds, bounds),
        capturedAtUptimeMs = 0,
        nodes = listOf(
            UiNode(listOf(0), "button", null, null, null, bounds, visible = true, enabled = true, clickable = true, checked = null),
            UiNode(listOf(1), "counter", value, null, null, bounds, visible = true, enabled = true, clickable = false, checked = null),
        ),
    )

    private inner class FakeDriver(
        private val fresh: ScreenSnapshot = screen("0"),
        private val after: UiResult<ScreenSnapshot> = UiResult.Available(screen("1")),
        private val staleBefore: Boolean = false,
        private val staleAfter: Boolean = false,
        /** The first this-many looks find the node, but nothing the tap can act on. */
        private val notActionableLooks: Int = 0,
        /** The first this-many taps find the screen changed under them before anything is sent. */
        private val staleLooks: Int = 0,
        /** The first this-many taps find another window active. */
        private val wrongWindowLooks: Int = 0,
    ) : UiNodeDriver {
        var dispatches = 0
        var attempts = 0
        var gestures = emptyList<DisplayStroke>()

        override suspend fun observe(packageName: String): UiResult<ScreenSnapshot> =
            if (dispatches == 0) UiResult.Available(screen("0")) else after

        override suspend fun gesture(
            snapshot: ScreenSnapshot,
            guard: TargetSpec,
            strokes: List<DisplayStroke>,
            acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
            onDispatchStarted: () -> Unit,
        ): UiResult<Unit> {
            assertEquals(tap, guard)
            if (!acceptsFreshSnapshot(fresh)) return UiResult.Failed(UiFailure.PRECONDITION_FAILED)
            onDispatchStarted()
            gestures = strokes
            dispatches++
            return UiResult.Available(Unit)
        }

        override suspend fun tap(
            snapshot: ScreenSnapshot,
            target: TargetSpec,
            allowClickableAncestor: Boolean,
            acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
            onDispatchStarted: () -> Unit,
        ): UiResult<TapDispatch> {
            attempts++
            if (staleBefore && attempts == 1) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            if (attempts <= staleLooks) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            if (attempts <= wrongWindowLooks) return UiResult.Failed(UiFailure.WRONG_WINDOW)
            if (attempts <= notActionableLooks) return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
            if (!acceptsFreshSnapshot(fresh)) return UiResult.Failed(UiFailure.PRECONDITION_FAILED)
            onDispatchStarted()
            dispatches++
            if (staleAfter) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            return UiResult.Available(TapDispatch(1, 0))
        }
    }
}
