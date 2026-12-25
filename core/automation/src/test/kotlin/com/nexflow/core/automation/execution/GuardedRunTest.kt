package com.nexflow.core.automation.execution

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class GuardedRunTest {
    private fun flow(type: ActionType, config: Map<String, String> = emptyMap()) = Flow(
        id = "f", schemaVersion = 2, name = "n", description = "", author = null, tags = emptyList(),
        enabled = true, createdAt = 0, updatedAt = 0, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(), actions = listOf(Action("a", type, config, 0, true)), variables = emptyList(),
    )

    /** What a flow upgraded from 1.x must keep: no screen queue, no time limit, no pause. */
    @Test
    fun `a v2 flow that looks for nothing on screen has no run control`() {
        assertNull(RunContext(flow(ActionType.DELAY)).control)
        assertNull(RunContext(flow(ActionType.UI_TAP, mapOf("x" to "1", "y" to "2"))).control)
    }

    @Test
    fun `looking for an element, or asking to debug, brings run control`() {
        assertNotNull(RunContext(flow(ActionType.UI_TAP)).control)
        assertNotNull(RunContext(flow(ActionType.DELAY), debug = RunDebugOptions(pauseBeforeFirstStep = true)).control)
    }
}
