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
package com.nexflow.data

import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.GlobalVariableJson
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.testing.testMetadata
import com.nexflow.trigger.OnceTrigger
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Shared FlowJson→domain mapper used by both JSON import and the AI assistant. */
class FlowJsonMapperTest {

    @Test
    fun `typed editor validates policy and preserves action identity while resolving binding`() {
        val initial = flowJson(enabled = false, actionType = "UI_LONG_PRESS",
            actionConfig = buildJsonObject { put("duration_ms", 500) })
        val flow = initial.copy(
            schemaVersion = 2,
            actions = initial.actions.map { it.copy(origin = ActionOrigin(bindingStatus = BindingStatus.NEEDS_BINDING)) },
            requirements = FlowRequirements("1.8.0", listOf("github"), listOf("ui.foreground", "ui.gestures")),
            execution = FlowExecution(allowedPackages = listOf("com.example.target")),
        ).toDomain()
        val original = flow.actions.single()
        val config = """{"duration_ms":750,"target":{"primary":{"kind":"NODE","package_name":"com.example.target","resource_id":"com.example.target:id/submit"}}}"""
        val draft = flow.applyTypedActionEdit(original, config, "", false) { _, _ -> error("Draft preflight") }
        assertEquals(BindingStatus.NEEDS_BINDING, draft.actions.single().origin?.bindingStatus)

        val updated = flow.applyTypedActionEdit(original, config, """{"timeout_ms":2000}""", true) { candidate, action ->
            assertEquals(action, candidate.actions.single())
            assertEquals(BindingStatus.VERIFIED, action.origin?.bindingStatus)
            null
        }
        val step = updated.actions.single()
        assertEquals(original.id, step.id)
        assertEquals(original.order, step.order)
        assertEquals(2000L, step.policy?.timeoutMs)
        assertFalse(updated.enabled)

        assertThrows(IllegalArgumentException::class.java) {
            flow.applyTypedActionEdit(original, config, """{"timeout_ms":"2000"}""", true) { _, _ -> null }
        }
        assertThrows(IllegalArgumentException::class.java) {
            flow.applyTypedActionEdit(original, config, "", true) { _, _ -> "unsupported" }
        }
        assertThrows(IllegalArgumentException::class.java) {
            updated.applyTypedActionEdit(original, config, "", true) { _, _ -> null }
        }
    }

    private fun flowJson(
        enabled: Boolean = true,
        triggerType: String = "MANUAL",
        actionType: String = "TOAST",
        actionConfig: JsonObject = buildJsonObject { put("message", "hi") },
        triggerLogic: String = "ALL",
        createdAt: String = "2026-01-02T03:04:05Z",
        variables: List<VariableJson> = emptyList(),
    ) = FlowJson(
        schemaVersion = 2,
        id = "0f0e0d0c-0b0a-4908-8706-050403020100",
        name = "Sample",
        description = "desc",
        tags = listOf("tag"),
        enabled = enabled,
        createdAt = createdAt,
        updatedAt = "2026-01-02T03:04:05Z",
        triggers = listOf(TriggerJson("t1", triggerType, buildJsonObject { })),
        triggerLogic = triggerLogic,
        conditions = emptyList(),
        actions = listOf(ActionJson("a1", actionType, actionConfig, order = 0, enabled = true)),
        variables = variables,
        requirements = testMetadata.requirements,
        execution = testMetadata.execution,
    )

    /**
     * A "once" moment in a file or an AI reply belongs to another device or another day and is
     * already spent; kept, the imported trigger would never fire. Dropped, the engine arms it
     * afresh when the flow is enabled here.
     */
    @Test
    fun `a once trigger's fixed moment does not travel`() {
        val json = flowJson().copy(
            triggers = listOf(
                TriggerJson(
                    "t1",
                    "TIME",
                    buildJsonObject {
                        put("time", "08:00")
                        put("repeat", "ONCE")
                        put(OnceTrigger.KEY_AT, "1700000000000")
                    },
                ),
            ),
        )
        val config = json.toDomain().triggers.single().config
        assertEquals(mapOf("time" to "08:00", "repeat" to "ONCE"), config)
    }

    @Test
    fun `forceDisabled is the default and overrides the json flag`() {
        assertFalse(flowJson(enabled = true).toDomain().enabled)
        assertTrue(flowJson(enabled = true).toDomain(forceDisabled = false).enabled)
        assertFalse(flowJson(enabled = false).toDomain(forceDisabled = false).enabled)
    }

    @Test
    fun `known types, logic and timestamps map through`() {
        val domain = flowJson().toDomain()
        assertEquals("0f0e0d0c-0b0a-4908-8706-050403020100", domain.id)
        assertEquals(TriggerType.MANUAL, domain.triggers.single().type)
        assertEquals(ActionType.TOAST, domain.actions.single().type)
        assertEquals(TriggerLogic.ALL, domain.triggerLogic)
        assertEquals(
            java.time.Instant.parse("2026-01-02T03:04:05Z").toEpochMilli(),
            domain.createdAt,
        )
        assertEquals("hi", domain.actions.single().config["message"])
    }

    @Test
    fun `unknown types cannot be mapped into executable actions or triggers`() {
        assertThrows(IllegalArgumentException::class.java) { flowJson(triggerType = "FUTURE_TRIGGER").toDomain() }
        assertThrows(IllegalArgumentException::class.java) { flowJson(actionType = "FUTURE_ACTION").toDomain() }
        assertThrows(IllegalArgumentException::class.java) { flowJson(triggerLogic = "SOMETIMES").toDomain() }
    }

    @Test
    fun `unparseable createdAt falls back to now`() {
        val before = System.currentTimeMillis()
        val domain = flowJson(createdAt = "not-a-date").toDomain()
        assertTrue(domain.createdAt >= before)
    }

    @Test
    fun `non-primitive config values keep their JSON text`() {
        val domain = flowJson(
            actionType = "SHOW_MENU",
            actionConfig = buildJsonObject {
                putJsonArray("options") {
                    add("A")
                    add("B")
                }
            },
        ).toDomain()
        // Editor stores menu options as a JSON array string; the mapper must match
        assertEquals("""["A","B"]""", domain.actions.single().config["options"])
    }

    @Test
    fun `new editor values use catalog types and survive export and import`() {
        val action = com.nexflow.core.automation.model.Action(
            "a", ActionType.BRIGHTNESS_ADJUST, mapOf("level" to "42", "extra_dim" to "false"), 0, true,
        )
        val trigger = com.nexflow.core.automation.model.Trigger(
            "t", TriggerType.TIME, mapOf("days" to "MON,WED", "time" to "08:00"),
        )
        val saved = flowJson().toDomain().copy(actions = listOf(action), triggers = listOf(trigger)).toFlowJson()
        assertEquals(JsonPrimitive(42), saved.actions.single().config["level"])
        assertEquals(JsonPrimitive(false), saved.actions.single().config["extra_dim"])
        val days = buildJsonObject { putJsonArray("days") { add("MON"); add("WED") } }
        assertEquals(days["days"], saved.triggers.single().config["days"])
        val restored = FlowSerializer.decode(FlowSerializer.encode(saved)).getOrThrow().toDomain()
        assertEquals("MON,WED", restored.triggers.single().config["days"])
        val edited = restored.actions.single().withTextFields(mapOf("level" to "43", "extra_dim" to "true"))
        assertEquals(JsonPrimitive(43), edited.configJson["level"])
        assertEquals(JsonPrimitive(true), edited.configJson["extra_dim"])
    }

    // ----- global_variables (optional field, added after the first releases) -----

    @Test
    fun `global variable declarations round-trip through the file format`() {
        val encoded = FlowSerializer.encode(
            flowJson().copy(
                globalVariables = listOf(GlobalVariableJson("counter", "INTEGER", "0")),
            ),
        )
        val decoded = FlowSerializer.decode(encoded).getOrThrow()
        assertEquals("counter", decoded.globalVariables.single().name)
        assertEquals("0", decoded.globalVariables.single().defaultValue)
    }

    @Test
    fun `declared variables survive the import`() {
        // They used to be dropped on the floor: the mapper hardcoded an empty list, so every
        // exported flow came back with none of its variables. At runtime that is not a missing
        // declaration but a wrong result — "{{counter}} + 1" with no counter is not arithmetic,
        // so the literal text got stored in the variable and shown to the user.
        val flow = flowJson(
            variables = listOf(
                VariableJson("counter", "INTEGER", JsonPrimitive("5")),
                VariableJson("label", "STRING", JsonPrimitive("hi")),
            ),
        ).toDomain()

        assertEquals(listOf("counter", "label"), flow.variables.map { it.name })
        assertEquals(VariableType.INTEGER, flow.variables[0].type)
        assertEquals("5", flow.variables[0].defaultValue)
    }

    @Test
    fun `a variable default keeps its content rather than its JSON spelling`() {
        // A typed default arrives as a JsonElement. Taking toString() would store a string
        // default still wrapped in the quotes it was written with.
        val flow = flowJson(
            variables = listOf(
                VariableJson("n", "INTEGER", JsonPrimitive(5)),
                VariableJson("s", "STRING", JsonPrimitive("text")),
                VariableJson("b", "BOOLEAN", JsonPrimitive(true)),
            ),
        ).toDomain()

        assertEquals(listOf("5", "text", "true"), flow.variables.map { it.defaultValue })
    }

    @Test
    fun `unknown variable type is rejected`() {
        val file = flowJson(variables = listOf(VariableJson("v", "NUMBER", JsonPrimitive("1"))))
        assertThrows(IllegalArgumentException::class.java) { file.toDomain() }
    }

    @Test
    fun `a file written before global variables existed still decodes`() {
        val legacy = FlowSerializer.encode(flowJson())
            .replace(Regex(""",?\s*"global_variables"\s*:\s*\[]"""), "")
        assertFalse("global_variables" in legacy, "fixture must not contain the field")
        assertTrue(FlowSerializer.decode(legacy).getOrThrow().globalVariables.isEmpty())
    }
}
