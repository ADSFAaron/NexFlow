package com.nexflow.data

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.FlowSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FlowExportDocumentTest {
    /** The stored list goes stale when a step is added by a path that does not recompute it. */
    @Test
    fun `an exported v2 file declares what its steps need, not what was stored`() {
        val stale = FlowRequirements(minAppVersion = "0.1.0", flavors = listOf("github", "play"), capabilities = emptyList())
        val flow = Flow(
            id = "f", schemaVersion = 2, name = "n", description = "", author = null, tags = emptyList(),
            enabled = false, createdAt = 0, updatedAt = 0, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
            conditions = emptyList(),
            actions = listOf(Action("a", ActionType.UI_TAP, mapOf("x" to "1", "y" to "2"), 0, true)),
            variables = emptyList(),
            metadata = FlowMetadata(stale, FlowExecution(), source = null),
        )

        val exported = FlowExportDocument.of(flow, globals = emptyList())

        assertEquals(listOf("github"), exported.requirements?.flavors)
        assertEquals(listOf("ui.gestures"), exported.requirements?.capabilities)
        val reread = FlowSerializer.decodeForVersion(FlowSerializer.encode(exported), 2).getOrThrow()
        assertEquals(emptyList<Any>(), FlowSchemaValidator.validate(reread, expectedVersion = 2).filter { it.isError })
    }
}
