package com.nexflow.core.flowschema

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ScreenGesturesTest {
    private val fixture: FlowJson by lazy {
        val text = checkNotNull(javaClass.getResourceAsStream("/flows/v2-ui-tap.flow")).bufferedReader().use { it.readText() }
        decodeFlowObject(Json.parseToJsonElement(text).jsonObject, version = 2)
    }

    private fun config(vararg fields: Pair<String, String>) =
        JsonObject(fields.associate { (key, value) -> key to JsonPrimitive(value) })

    private fun flowWith(type: String, config: JsonObject, policy: ActionPolicy? = null) =
        fixture.copy(actions = listOf(fixture.actions.single().copy(type = type, config = config, policy = policy)))

    @Test
    fun `coordinate steps need only the gesture capability, so they stay off Play`() {
        val steps = mapOf(
            "UI_TAP" to config("x" to "540", "y" to "{{row}}", "duration" to "80"),
            "UI_GESTURE" to config("x1" to "1", "y1" to "2", "x2" to "3", "y2" to "4"),
        )
        steps.forEach { (type, fields) ->
            val flow = flowWith(type, fields)
            val inspected = inspectFlowExecution(flow)
            assertEquals(emptyList<ValidationError>(), inspected.errors, type)
            assertEquals(setOf("ui.gestures"), inspected.capabilities - "actions.policy", type)
            assertEquals(listOf("github"), FlowCatalog.bundled.requirementsFor(flow).flavors, type)
        }
    }

    @Test
    fun `a coordinate step cannot also look for an element or wait on a policy`() {
        val target = checkNotNull(fixture.actions.single().config["target"])
        val mixed = JsonObject(config("x" to "1", "y" to "2") + ("target" to target))
        assertEquals(listOf("actions[0].config"), inspectFlowExecution(flowWith("UI_TAP", mixed)).errors.map { it.field })

        val withPolicy = flowWith("UI_TAP", config("x" to "1", "y" to "2"), ActionPolicy(timeoutMs = 1_000))
        assertEquals(listOf("actions[0].policy"), inspectFlowExecution(withPolicy).errors.map { it.field })
    }

    @Test
    fun `an unfinished coordinate step stays one, and only steps that look for something are guarded`() {
        val blank = JsonObject(ScreenGestures.complete("UI_TAP", emptyMap()).mapValues { JsonPrimitive(it.value) })
        assertTrue(ScreenGestures.matches("UI_TAP", blank))
        assertFalse(isGuardedUiStep("UI_TAP", blank))

        assertTrue(isGuardedUiStep("UI_TAP", JsonObject(emptyMap())))
        assertTrue(isGuardedUiStep("UI_WAIT", JsonObject(emptyMap())))
        assertFalse(isGuardedUiStep("TEXT_TRANSFORM", JsonObject(emptyMap())))
        assertFalse(isGuardedUiStep("TOAST", JsonObject(emptyMap())))
    }

    /** What 1.x flows really hold: a day picker left empty, a number taken from a variable. */
    @Test
    fun `v2 accepts an unfilled field and a variable where a number goes, but not other text`() {
        fun errors(count: String, days: String): List<String> {
            val repeat = fixture.actions.single().copy(type = "REPEAT_BLOCK", config = config("count" to count), policy = null)
            val end = repeat.copy(id = "end", type = "END_REPEAT", config = JsonObject(emptyMap()), order = 1)
            val time = TriggerJson("time", "TIME", config("time" to "08:00", "days" to days))
            val flow = fixture.copy(actions = listOf(repeat, end), triggers = listOf(time))
            return FlowSchemaValidator.validate(flow.copy(requirements = FlowCatalog.bundled.requirementsFor(flow)), expectedVersion = 2)
                .filter { it.isError }.map { it.field }
        }

        assertEquals(emptyList<String>(), errors(count = "{{times}}", days = ""))
        assertEquals(listOf("actions[0].config.count"), errors(count = "often", days = ""))
    }
}
