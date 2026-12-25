package com.nexflow.executor

import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionPreflight
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.ui.flows.detail.config.ActionKind
import com.nexflow.ui.flows.detail.config.kind
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ScreenStepTest {
    @Test
    fun `a new coordinate step is a UI action and reads back as the form it was made with`() {
        val tap = ActionKind(ActionType.UI_TAP, screen = true).toAction(mapOf("x" to "540"), 0)
        assertEquals(ActionType.UI_TAP, tap.type)
        assertEquals(mapOf("x" to "540", "y" to ""), tap.config.toMap())
        assertEquals(ActionKind(ActionType.UI_TAP, screen = true), tap.kind)

        // Nothing typed yet must not turn it into a step that looks for an element.
        val swipe = ActionKind(ActionType.UI_GESTURE, screen = true).toAction(emptyMap(), 1)
        assertEquals(ActionKind(ActionType.UI_GESTURE, screen = true), swipe.kind)

        val guarded = ActionKind(ActionType.UI_TAP).toAction(emptyMap(), 3)
        assertEquals(ActionKind(ActionType.UI_TAP), guarded.kind)
    }

    @Test
    fun `each form of the step goes to its own executor`() = runTest {
        val ran = mutableListOf<String>()
        fun record(name: String) = object : ActionPreflight {
            override val supportedType = ActionType.UI_TAP
            override fun rejection(flow: Flow, action: Action): String = name
            override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                ran += name
                return ActionResult.Success
            }
        }
        val screen: ActionExecutor = record("screen")
        val executor = ScreenOrGuardedExecutor(screen, record("guarded"))
        val screenTap = ActionKind(ActionType.UI_TAP, screen = true).toAction(emptyMap(), 0)
        val elementTap = ActionKind(ActionType.UI_TAP).toAction(emptyMap(), 1)

        executor.execute(screenTap, mutableMapOf())
        executor.execute(elementTap, mutableMapOf())

        assertEquals(listOf("screen", "guarded"), ran)
        val flow = Flow(
            id = "f", schemaVersion = 2, name = "n", description = "", author = null, tags = emptyList(),
            enabled = false, createdAt = 0, updatedAt = 0, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
            conditions = emptyList(), actions = listOf(screenTap, elementTap), variables = emptyList(),
        )
        assertNull(executor.rejection(flow, screenTap))
        assertEquals("guarded", executor.rejection(flow, elementTap))
    }
}
