package com.nexflow.core.flowschema

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LegacyFlowUpgradeTest {
    private val catalog = FlowCatalog.bundled
    private val id = "3f2b1c9a-1d4e-4f6a-9b8c-7d6e5f4a3b2c"

    private fun flow(
        triggers: List<TriggerJson> = emptyList(),
        conditions: List<ConditionJson> = emptyList(),
        actions: List<ActionJson> = emptyList(),
        variables: List<VariableJson> = emptyList(),
    ) = FlowJson(
        schemaVersion = 1, id = id, name = "n", description = "", tags = emptyList(), enabled = true,
        createdAt = "2026-01-01T00:00:00Z", updatedAt = "2026-01-01T00:00:00Z",
        triggers = triggers, triggerLogic = "ANY", conditions = conditions, actions = actions, variables = variables,
    )

    private fun config(vararg fields: Pair<String, String>) = JsonObject(fields.associate { (k, v) -> k to JsonPrimitive(v) })

    private fun action(type: String, config: JsonObject) = ActionJson(id, type, config, order = 0, enabled = true)

    /** Every field filled the way 1.x stored what an editor typed: as text. */
    private fun sample(entry: FlowCatalog.StepEntry, override: String? = null): JsonObject {
        val unit = entry.keys.values.firstNotNullOfOrNull { it.unitRanges }?.entries?.first()
        return JsonObject(entry.keys.mapValues { (_, field) ->
            JsonPrimitive(
                override ?: when {
                    field.unitRanges != null -> unit!!.value.first().toString()
                    field.input == "Unit" && unit != null -> unit.key
                    field.values != null -> field.values!!.first()
                    field.valueType == FlowCatalog.ValueType.INTEGER -> (field.min ?: 1).toString()
                    field.valueType == FlowCatalog.ValueType.BOOLEAN -> "true"
                    field.input == "DayPicker" -> "MON,TUE"
                    field.input == "MenuOptionList" -> """["a","b"]"""
                    else -> "text"
                },
            )
        })
    }

    private fun assertSameText(entry: FlowCatalog.StepEntry, before: JsonObject, after: JsonObject, step: String) {
        assertEquals(before.keys, after.keys, step)
        for ((key, value) in before) {
            val field = entry.keys[key]
            assertEquals(value.fieldText(field), after.getValue(key).fieldText(field), "$step.$key")
        }
    }

    private fun configErrors(flow: FlowJson) = FlowSchemaValidator.validate(flow, expectedVersion = 2)
        .filter { it.isError && (".config" in it.field || it.field.startsWith("requirements") || it.field.startsWith("execution")) }

    @Test
    fun `every step keeps its text and passes schema 2, filled, blank or templated`() {
        for (override in listOf(null, "", "{{value}}")) {
            for ((type, entry) in catalog.triggers) {
                val before = sample(entry, override)
                val after = LegacyFlowUpgrade.upgrade(flow(triggers = listOf(TriggerJson(id, type, before))))
                assertSameText(entry, before, after.triggers.single().config, "$type '$override'")
                assertEquals(emptyList<ValidationError>(), configErrors(after), "$type '$override'")
            }
            for ((type, entry) in catalog.conditions) {
                val before = sample(entry, override)
                val after = LegacyFlowUpgrade.upgrade(flow(conditions = listOf(ConditionJson(id, type, before, false))))
                assertSameText(entry, before, after.conditions.single().config, "$type '$override'")
                assertEquals(emptyList<ValidationError>(), configErrors(after), "$type '$override'")
            }
            for ((type, entry) in catalog.actions - LegacyFlowUpgrade.screenStepNames.keys) {
                // SET_VARIABLE has a renamed key; its test is below.
                val before = sample(entry, override)
                val after = LegacyFlowUpgrade.upgrade(flow(actions = listOf(action(type, before))))
                assertEquals(type, after.actions.single().type)
                assertSameText(entry, before, after.actions.single().config, "$type '$override'")
                assertEquals(emptyList<ValidationError>(), configErrors(after), "$type '$override'")
            }
        }
    }

    @Test
    fun `values get the JSON type their field declares`() {
        val after = LegacyFlowUpgrade.upgrade(
            flow(
                triggers = listOf(TriggerJson(id, "TIME", config("time" to "08:00", "days" to ""))),
                actions = listOf(action("VOLUME_ADJUST", config("volume_percent" to "40"))),
            ),
        )

        assertEquals("[]", after.triggers.single().config.getValue("days").toString())
        assertEquals("40", after.actions.single().config.getValue("volume_percent").toString())
    }

    @Test
    fun `tap and swipe become screen-coordinate steps with every coordinate written`() {
        val after = LegacyFlowUpgrade.upgrade(
            flow(
                actions = listOf(
                    action("SIMULATE_TAP", JsonObject(mapOf("x" to JsonPrimitive(100), "duration" to JsonPrimitive("500")))),
                    action("SIMULATE_SWIPE", config("x1" to "1", "y1" to "2", "x2" to "{{x}}", "y2" to "4")),
                    action("SIMULATE_TAP", JsonObject(emptyMap())),
                ),
            ),
        )

        val (tap, swipe, empty) = after.actions
        assertEquals("UI_TAP", tap.type)
        assertEquals(config("x" to "100", "y" to "", "duration" to "500"), tap.config)
        assertEquals("UI_GESTURE", swipe.type)
        assertEquals(config("x1" to "1", "y1" to "2", "x2" to "{{x}}", "y2" to "4"), swipe.config)
        assertTrue(ScreenGestures.matches(empty.type, empty.config))
        assertEquals(emptyList<ValidationError>(), FlowSchemaValidator.validate(after, expectedVersion = 2).filter { it.isError })
        // Coordinates still need the build that can press the screen.
        assertEquals(listOf("github"), after.requirements!!.flavors)
        assertEquals(listOf("ui.gestures"), after.requirements!!.capabilities)
    }

    @Test
    fun `condition types are upper-cased, unknown ones and their settings are kept`() {
        val after = LegacyFlowUpgrade.upgrade(
            flow(
                conditions = listOf(
                    ConditionJson(id, " charging ", config("_negate" to "false"), negate = true),
                    ConditionJson(id, "UNKNOWN", config("m_classType" to "Whatever"), negate = false),
                ),
            ),
        )

        assertEquals(listOf("CHARGING", "UNKNOWN"), after.conditions.map { it.type })
        assertEquals(config("m_classType" to "Whatever"), after.conditions[1].config)
        assertTrue(after.conditions[0].negate)
    }

    @Test
    fun `SET_VARIABLE's old name key is renamed, without beating a newer one`() {
        val after = LegacyFlowUpgrade.upgrade(
            flow(
                actions = listOf(
                    action("SET_VARIABLE", config("name" to "a", "value" to "1")),
                    action("SET_VARIABLE", config("name" to "old", "variable_name" to "new", "value" to "1")),
                ),
            ),
        )

        assertEquals(config("value" to "1", "variable_name" to "a"), after.actions[0].config)
        assertEquals(config("value" to "1", "variable_name" to "new"), after.actions[1].config)
    }

    @Test
    fun `a default that is not of the variable's type turns it into text`() {
        fun variable(name: String, type: String, value: JsonElement) = VariableJson(name, type, value)
        val after = LegacyFlowUpgrade.upgrade(
            flow(
                variables = listOf(
                    variable("count", "INTEGER", JsonPrimitive("5")),
                    variable("blank", "INTEGER", JsonPrimitive("")),
                    variable("flag", "BOOLEAN", JsonPrimitive("yes")),
                    variable("rate", "DECIMAL", JsonPrimitive("12345678901234567890.5")),
                    variable("text", "STRING", JsonPrimitive(7)),
                ),
            ),
        )

        assertEquals(listOf("INTEGER", "STRING", "STRING", "DECIMAL", "STRING"), after.variables.map { it.type })
        assertEquals(
            listOf("5", "\"\"", "\"yes\"", "12345678901234567890.5", "\"7\""),
            after.variables.map { FlowSerializer.encode(flow(variables = listOf(it))).substringAfter("\"default_value\":").substringBefore('}') },
        )
        assertEquals(emptyList<ValidationError>(), FlowSchemaValidator.validate(after, expectedVersion = 2).filter { it.isError })
    }

    @Test
    fun `a schema 2 flow, and a row claiming steps 1 x never had, come back as they are`() {
        val upgraded = LegacyFlowUpgrade.upgrade(flow(actions = listOf(action("TOAST", config("message" to "hi")))))
        assertEquals(upgraded, LegacyFlowUpgrade.upgrade(upgraded))

        val impossible = flow(actions = listOf(action("UI_GLOBAL_ACTION", config("action" to "BACK"))))
        assertEquals(impossible, LegacyFlowUpgrade.upgrade(impossible))
        assertFalse(impossible.schemaVersion == 2)
    }
}
