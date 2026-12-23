package com.nexflow.ai

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.data.toFlowJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Revising a v2 flow: what the assistant is shown, and what comes back from it. */
class AssistantV2EditTest {
    private val target = TargetSpec(
        Locator.Node("com.example.app", text = TextMatch(TextMatchMode.EXACT, "Private label")),
    )
    private val recorded = Action(
        "recorded", ActionType.UI_TAP, JsonObject(mapOf("target" to Json.encodeToJsonElement(target))), 0, true,
    )
    private val flow = Flow(
        id = "f", schemaVersion = 2, name = "n", description = "", author = null, tags = emptyList(),
        enabled = true, createdAt = 0, updatedAt = 0, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = listOf(recorded, Action("tap", ActionType.UI_TAP, mapOf("x" to "10", "y" to "20"), 1, true)),
        variables = emptyList(),
        metadata = FlowMetadata(
            FlowRequirements("1.9.0", listOf("github"), emptyList()),
            FlowExecution(allowedPackages = listOf("com.example.app")),
        ),
    )
    private val base = flow.toFlowJson()

    private fun kept(ref: String) = "KEPT_STEP" to buildJsonObject { put("ref", ref) }

    private fun draft(vararg actions: Pair<String, JsonObject>) = FlowDraftMapper.fromArgs(
        buildJsonObject {
            put("name", "n")
            put("description", "")
            putJsonArray("triggers") {
                add(buildJsonObject {
                    put("type", "TIME")
                    put("config", buildJsonObject { put("time", "08:00"); put("days", "MON,TUE") })
                })
            }
            putJsonArray("actions") {
                actions.forEach { (type, config) -> add(buildJsonObject { put("type", type); put("config", config) }) }
            }
        },
        base = base,
    )

    @Test
    fun `the assistant is shown a screen step's id and type, not what it looks for`() {
        val shown = FlowContextFormatter.format(flow)

        assertTrue("KEPT_STEP config: {\"ref\":\"recorded\"} — a UI_TAP step" in shown, shown)
        assertFalse("Private label" in shown)
        assertFalse("com.example.app" in shown)
        assertTrue("SIMULATE_TAP config: {\"x\":\"10\",\"y\":\"20\"}" in shown, shown)
    }

    @Test
    fun `a revision stays v2, keeps the screen step as it was and types the rest`() {
        val result = draft(
            "SIMULATE_TAP" to buildJsonObject { put("x", 30); put("y", "40") },
            kept("recorded"),
            "REPEAT_BLOCK" to buildJsonObject { put("count", "3") },
            "END_REPEAT" to buildJsonObject {},
        )

        assertEquals(emptyList<String>(), result.errors)
        val revised = checkNotNull(result.flow)
        assertEquals(2, revised.schemaVersion)
        assertEquals(listOf("UI_TAP", "UI_TAP", "REPEAT_BLOCK", "END_REPEAT"), revised.actions.map { it.type })
        assertEquals(mapOf("x" to JsonPrimitive("30"), "y" to JsonPrimitive("40")), revised.actions[0].config.toMap())
        assertEquals("recorded", revised.actions[1].id)
        assertEquals(1, revised.actions[1].order)
        assertEquals(recorded.configJson, revised.actions[1].config)
        assertEquals(JsonPrimitive(3), revised.actions[2].config["count"])
        assertEquals(base.execution, revised.execution)
        assertTrue(revised.triggers.single().config["days"] is kotlinx.serialization.json.JsonArray)
    }

    @Test
    fun `a screen step left out, repeated or made up goes back to the assistant`() {
        val toast = "TOAST" to buildJsonObject { put("message", "hi") }

        assertNull(draft(toast).flow)
        assertNull(draft(kept("recorded"), kept("recorded")).flow)
        assertNull(draft(kept("recorded"), kept("invented")).flow)
    }

    @Test
    fun `saving uses the stored screen step, and does not bring back a deleted one`() {
        val proposal = checkNotNull(draft(kept("recorded"), "TOAST" to buildJsonObject { put("message", "hi") }).flow)
        val rebound = base.actions.first().copy(config = JsonObject(emptyMap()))

        val merged = FlowEditMerge.apply(base.copy(actions = listOf(rebound)), proposal)
        assertEquals(rebound.config, merged.actions.first().config)

        val withoutIt = FlowEditMerge.apply(base.copy(actions = base.actions.drop(1)), proposal)
        assertEquals(listOf("TOAST"), withoutIt.actions.map { it.type })
        assertEquals(emptyList<String>(), withoutIt.requirements?.capabilities)
    }
}
