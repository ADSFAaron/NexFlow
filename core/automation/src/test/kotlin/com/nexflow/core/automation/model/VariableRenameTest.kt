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
package com.nexflow.core.automation.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class VariableRenameTest {

    @Test
    fun `references and bare names follow the variable, everything else stays`() {
        val renamed = flow(
            step(ActionType.TOAST, "message" to text("{{n}} {{ n }} {{name}} n")),
            step(ActionType.SET_VARIABLE, "variable_name" to text("n"), "value" to text("{{n}} + 1")),
            step(ActionType.HTTP_REQUEST, "response_var" to text("n")),
            step(ActionType.ASK_INPUT, "output_variable" to text("n")),
            step(ActionType.UI_QUERY, "output_variable" to text("other"), "status_variable" to text("n")),
            step(ActionType.SHOW_MENU, "options" to JsonArray(listOf(text("{{n}}"), text("no")))),
            // "n" here is just what the toast says.
            step(ActionType.TOAST, "message" to text("n")),
            step(ActionType.UI_TAP, "target" to JsonObject(mapOf("text" to text("{{n}}")))),
        ).renameVariableReferences("n", "count").actions.map { it.configJson }

        assertEquals(text("{{count}} {{count}} {{name}} n"), renamed[0]["message"])
        assertEquals(text("count"), renamed[1]["variable_name"])
        assertEquals(text("{{count}} + 1"), renamed[1]["value"])
        assertEquals(text("count"), renamed[2]["response_var"])
        assertEquals(text("count"), renamed[3]["output_variable"])
        assertEquals(text("other"), renamed[4]["output_variable"])
        assertEquals(text("count"), renamed[4]["status_variable"])
        assertEquals(JsonArray(listOf(text("{{count}}"), text("no"))), renamed[5]["options"])
        assertEquals(text("n"), renamed[6]["message"])
        // A screen target is matched against the screen as written; runs never fill it in.
        assertEquals(JsonObject(mapOf("text" to text("{{n}}"))), renamed[7]["target"])
    }

    @Test
    fun `a global keeps its prefix and leaves the flow's own variable of that name`() {
        val renamed = flow(step(ActionType.SET_VARIABLE, "variable_name" to text("g:n"), "value" to text("{{g:n}}{{n}}")))
            .renameVariableReferences("g:n", "g:m").actions.single().configJson

        assertEquals(text("g:m"), renamed["variable_name"])
        assertEquals(text("{{g:m}}{{n}}"), renamed["value"])
    }

    @Test
    fun `conditions follow too`() {
        val condition = Condition("c", "EXPRESSION", JsonObject(mapOf("expression" to text("{{n}} > 1"))), false)

        val renamed = flow().copy(conditions = listOf(condition)).renameVariableReferences("n", "m")

        assertEquals(text("{{m}} > 1"), renamed.conditions.single().configJson["expression"])
    }

    private fun text(value: String) = JsonPrimitive(value)

    private fun step(type: ActionType, vararg config: Pair<String, kotlinx.serialization.json.JsonElement>) =
        Action("step", type, JsonObject(mapOf(*config)), 0, true)

    private fun flow(vararg actions: Action) = Flow(
        id = "f", schemaVersion = 2, name = "f", description = "", author = null, tags = emptyList(),
        enabled = false, createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(), actions = actions.toList(), variables = emptyList(),
    )
}
