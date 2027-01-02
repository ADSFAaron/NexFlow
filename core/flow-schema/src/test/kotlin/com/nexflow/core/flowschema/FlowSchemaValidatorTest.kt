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
package com.nexflow.core.flowschema

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Import refuses a file only on [ValidationError.Severity.ERROR], so the split between errors and
 * warnings decides what a user can import. Anything NexFlow's own editor can produce must stay a
 * warning, or a flow exported from the app would not import back.
 */
class FlowSchemaValidatorTest {

    private var n = 0
    private fun uuid() = "00000000-0000-4000-8000-%012d".format(n++)

    private fun valid() = FlowJson(
        schemaVersion = 2, id = uuid(), name = "Morning", description = "", tags = emptyList(),
        enabled = false, createdAt = "2026-01-01T00:00:00Z", updatedAt = "2026-01-01T00:00:00Z",
        triggers = listOf(TriggerJson(uuid(), "TIME", JsonObject(emptyMap()))),
        triggerLogic = "ANY", conditions = emptyList(),
        actions = listOf(ActionJson(uuid(), "TOAST", JsonObject(emptyMap()), order = 0, enabled = true)),
        variables = emptyList(),
        execution = FlowExecution(),
    )

    /** With what the steps need filled in, as every producer of a flow does. */
    private fun FlowJson.problems() =
        FlowSchemaValidator.validate(copy(requirements = FlowCatalog.bundled.requirementsFor(this)))

    @Test
    fun `catalog checks the selected unit on the JVM`() {
        val flow = valid()
        fun delay(unit: String) = flow.copy(actions = listOf(flow.actions.single().copy(
            type = "DELAY",
            config = JsonObject(mapOf("duration_value" to JsonPrimitive(4000), "duration_unit" to JsonPrimitive(unit))),
        )))
        assertTrue(delay("MS").problems().isEmpty())
        val problem = delay("SEC").problems().single()
        assertEquals("actions[0].config.duration_value", problem.field)
        assertTrue("0..3600" in problem.message)
    }

    @Test
    fun `required capabilities include foreground changes and exclude background HTTP`() {
        val flow = valid()
        fun needs(type: String) = FlowCatalog.bundled.requirementsFor(flow.copy(
            actions = listOf(flow.actions.single().copy(type = type)),
        ))
        assertEquals(listOf("ui.foreground"), needs("OPEN_APP").capabilities)
        assertTrue(needs("HTTP_REQUEST").capabilities.isEmpty())
        assertEquals(listOf("github"), needs("CALL_PHONE").flavors)
    }

    @Test
    fun `client version is checked against the same requirements used by the index`() {
        val catalog = FlowCatalog.bundled.copy(formatSince = mapOf(2 to "1.8.0"))
        val flow = valid().let { it.copy(requirements = catalog.requirementsFor(it)) }
        val problems = FlowSchemaValidator.validate(flow, catalog, appVersion = "1.7.3")
        assertEquals("requirements.min_app_version", problems.single().field)
        assertTrue(FlowSchemaValidator.validate(flow, catalog, appVersion = "1.10.0").isEmpty())
    }

    private fun blocks(vararg types: String): List<ValidationError> = valid().copy(
        actions = types.mapIndexed { index, type ->
            ActionJson(uuid(), type, JsonObject(emptyMap()), index, true)
        },
    ).problems().filter { it.isError }

    @Test
    fun `control flow must close the innermost block`() {
        assertTrue(blocks("IF_BLOCK", "SHOW_MENU", "MENU_CASE", "REPEAT_BLOCK", "END_REPEAT",
            "END_MENU", "ELSE_BLOCK", "END_IF").isEmpty())
        assertEquals("actions[2].type", blocks("IF_BLOCK", "REPEAT_BLOCK", "END_IF", "END_REPEAT").first().field)
        assertEquals("actions[2].type", blocks("IF_BLOCK", "ELSE_BLOCK", "ELSE_BLOCK", "END_IF").single().field)
        assertEquals("actions[0].type", blocks("MENU_CASE").single().field)
    }

    @Test
    fun `nesting limit counts all block types together`() {
        val types = List(10) { "IF_BLOCK" } + List(10) { listOf("SHOW_MENU", "MENU_CASE") }.flatten()
        val closing = List(10) { "END_MENU" } + List(10) { "END_IF" }
        assertTrue(blocks(*(types + closing).toTypedArray()).isEmpty())
        assertEquals("actions[30].type", blocks(*(types + "REPEAT_BLOCK").toTypedArray()).single().field)
    }

    @Test
    fun `a step no menu option would run is an error unless it is switched off`() {
        assertEquals("actions[1].type", blocks("SHOW_MENU", "TOAST", "MENU_CASE", "END_MENU").single().field)
    }

    @Test
    fun `version is validated before the action payload`() {
        for (version in listOf("99", "\"1\"", "null", "1.5")) {
            val json = """{"schema_version":$version,"actions":false}"""
            val failure = FlowSerializer.decode(json).exceptionOrNull()
            assertTrue(failure?.message.orEmpty().startsWith("/schema_version"), "$failure")
        }
    }

    @Test
    fun `unknown root fields are rejected`() {
        val encoded = FlowSerializer.encode(valid())
        val unknown = encoded.dropLast(1) + ""","unrecognized":true}"""
        assertTrue(FlowSerializer.decode(unknown).isFailure)
        assertTrue(FlowSerializer.decode(encoded).isSuccess)
    }

    @Test
    fun `flow size limit counts UTF-8 bytes`() {
        val text = "界".repeat(720_000)
        val json = FlowSerializer.encode(valid().copy(description = text))
        assertTrue(FlowSerializer.decode(json).exceptionOrNull()?.message.orEmpty().contains("2 MiB"))
    }

    @Test
    fun `a well-formed flow has no problems`() {
        assertEquals(emptyList<ValidationError>(), valid().problems())
    }

    @Test
    fun `what the editor can produce is only a warning`() {
        val flow = valid().copy(
            name = "x".repeat(101),
            description = "d".repeat(2001),
            triggers = emptyList(),
            actions = emptyList(),
            variables = listOf(VariableJson("my var", "STRING", JsonPrimitive(""))),
        )
        val problems = flow.problems()
        assertEquals(5, problems.size, "$problems")
        assertTrue(problems.none { it.isError }, "$problems")
    }

    @Test
    fun `ids that are not UUIDs only bother the store`() {
        // A MacroDroid import keeps the macro's numeric guids; such a flow must export and import back.
        val flow = valid().copy(
            id = "-4823749823749",
            triggers = listOf(TriggerJson("1234", "TIME", JsonObject(emptyMap()))),
            actions = listOf(ActionJson("5678", "TOAST", JsonObject(emptyMap()), order = 0, enabled = true)),
        )
        val problems = flow.problems()
        assertEquals(listOf("id", "triggers[0].id", "actions[0].id"), problems.map { it.field })
        assertTrue(problems.all { it.severity == ValidationError.Severity.STRICT }, "$problems")
    }

    @Test
    fun `what the app cannot store or run is an error`() {
        val ifBlock = ActionJson(uuid(), "IF_BLOCK", JsonObject(emptyMap()), order = 1, enabled = true)
        val cases = mapOf(
            "schema_version" to valid().copy(schemaVersion = 99),
            "name" to valid().copy(name = " "),
            "trigger_logic" to valid().copy(triggerLogic = "SOME"),
            "actions" to valid().let { it.copy(actions = it.actions + ifBlock) },
            "variables[0].type" to valid().copy(variables = listOf(VariableJson("ok", "LIST", JsonPrimitive("")))),
        )
        cases.forEach { (field, flow) ->
            val errors = flow.problems().filter { it.isError }
            assertTrue(errors.any { it.field == field }, "$field should be an error, got ${flow.problems()}")
        }
    }
}
