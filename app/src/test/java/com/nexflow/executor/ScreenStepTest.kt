package com.nexflow.executor

import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionPreflight
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.ui.flows.detail.config.editorAction
import com.nexflow.ui.flows.detail.config.editorType
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class ScreenStepTest {
    @Test
    fun `a new coordinate step is a UI action in v2 and reads back as the form it was made with`() {
        val tap = editorAction(2, ActionType.SIMULATE_TAP, mapOf("x" to "540"), 0)
        assertEquals(ActionType.UI_TAP, tap.type)
        assertEquals(mapOf("x" to "540", "y" to ""), tap.config.toMap())
        assertEquals(ActionType.SIMULATE_TAP, tap.editorType)

        // Nothing typed yet must not turn it into a step that looks for an element.
        val swipe = editorAction(2, ActionType.SIMULATE_SWIPE, emptyMap(), 1)
        assertEquals(ActionType.UI_GESTURE, swipe.type)
        assertEquals(ActionType.SIMULATE_SWIPE, swipe.editorType)

        assertEquals(ActionType.SIMULATE_TAP, editorAction(1, ActionType.SIMULATE_TAP, emptyMap(), 2).type)
        val guarded = editorAction(2, ActionType.UI_TAP, emptyMap(), 3)
        assertEquals(ActionType.UI_TAP, guarded.editorType)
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
        val screenTap = editorAction(2, ActionType.SIMULATE_TAP, emptyMap(), 0)
        val elementTap = editorAction(2, ActionType.UI_TAP, emptyMap(), 1)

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
