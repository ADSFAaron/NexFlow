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
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiTapConfig
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** A recorded step whose target is on a long page, below the part that is showing. */
class UiRevealTest {
    private val app = "com.nexflow.fixture"
    private val bounds = UiBounds(0, 0, 100, 100)
    private val button = TargetSpec(Locator.Node(app, resourceId = "footer_button"))

    @Test
    fun `a target below the visible part is scrolled into view and then tapped`() = runTest {
        val driver = FakeDriver(revealable = true)
        assertEquals(InterpreterResult.Success, execute(driver))
        assertEquals(1, driver.reveals)
        assertEquals(1, driver.taps)
    }

    @Test
    fun `a page that cannot scroll the target in fails as not tappable after the same bounded wait`() = runTest {
        val driver = FakeDriver(revealable = false)
        val error = execute(driver) as InterpreterResult.Failure
        assertEquals(LogText.of("ui_tap_failed", UiFailure.TARGET_NOT_ACTIONABLE), error.message)
        assertEquals(12, driver.looks)
        // Asked on the first look and every fourth after, not on all twelve.
        assertEquals(3, driver.reveals)
        assertEquals(0, driver.taps)
    }

    @Test
    fun `a visible target that is only disabled is not scrolled`() = runTest {
        val driver = FakeDriver(revealable = true, visible = true, enabled = false)
        assertEquals(InterpreterResult.Failure(LogText.of("ui_tap_failed", UiFailure.TARGET_NOT_ACTIONABLE)), execute(driver))
        assertEquals(0, driver.reveals)
    }

    private suspend fun execute(driver: FakeDriver): InterpreterResult =
        FlowInterpreter(mapOf(ActionType.UI_TAP to UiTapExecutor(driver))).execute(flow(), onStep = {})

    private fun flow() = Flow(
        id = "flow", schemaVersion = 2, name = "UI tap", description = "", author = null,
        tags = emptyList(), enabled = false, createdAt = 0, updatedAt = 0, triggers = emptyList(),
        triggerLogic = TriggerLogic.ANY, conditions = emptyList(),
        actions = listOf(Action(
            id = "tap", type = ActionType.UI_TAP, enabled = true, order = 0,
            configJson = Json.encodeToJsonElement(UiTapConfig(target = button)).jsonObject,
        )),
        variables = emptyList(),
        metadata = FlowMetadata(
            requirements = FlowRequirements("1.8.0", listOf("github"), listOf("ui.nodes")),
            execution = FlowExecution(allowedPackages = listOf(app)),
        ),
    )

    private inner class FakeDriver(
        /** Whether asking the page to show the target works. */
        private val revealable: Boolean,
        private var visible: Boolean = false,
        private val enabled: Boolean = true,
    ) : UiNodeDriver {
        var reveals = 0
        var looks = 0
        var taps = 0

        private fun screen() = ScreenSnapshot(
            ScreenIdentity(1, 1, 1, app, 0, 0, bounds, bounds, bounds),
            capturedAtUptimeMs = 0,
            nodes = listOf(UiNode(
                listOf(0), "footer_button", null, null, null, bounds,
                visible = visible, enabled = enabled, clickable = true, checked = null,
            )),
        )

        override suspend fun observe(packageName: String): UiResult<ScreenSnapshot> = UiResult.Available(screen())

        override suspend fun perform(
            snapshot: ScreenSnapshot,
            target: TargetSpec,
            command: NodeCommand,
            acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
            onDispatchStarted: () -> Unit,
        ): UiResult<Unit> {
            assertEquals(NodeCommand.ShowOnScreen, command)
            reveals++
            if (!revealable) return UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
            visible = true
            return UiResult.Available(Unit)
        }

        override suspend fun tap(
            snapshot: ScreenSnapshot,
            target: TargetSpec,
            allowClickableAncestor: Boolean,
            acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
            onDispatchStarted: () -> Unit,
        ): UiResult<TapDispatch> {
            looks++
            if (!visible || !enabled) return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
            onDispatchStarted()
            taps++
            return UiResult.Available(TapDispatch(1, 0))
        }
    }
}
