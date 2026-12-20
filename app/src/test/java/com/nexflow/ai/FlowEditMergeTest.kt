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
package com.nexflow.ai

import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ConditionJson
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.VariableJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class FlowEditMergeTest {

    private val existing = FlowJson(
        schemaVersion = 1,
        id = "f1",
        name = "Old",
        description = "Old description",
        author = "Someone",
        icon = "wb_sunny",
        iconColor = "#FF46A758",
        tags = listOf("morning"),
        enabled = true,
        createdAt = "2026-01-01T00:00:00Z",
        updatedAt = "2026-01-02T00:00:00Z",
        triggers = listOf(TriggerJson("t0", "MANUAL", JsonObject(emptyMap()))),
        triggerLogic = "ANY",
        conditions = listOf(ConditionJson("c1", "WIFI_CONNECTED", JsonObject(emptyMap()), negate = false)),
        actions = listOf(ActionJson("a0", "TOAST", JsonObject(emptyMap()), order = 0, enabled = false)),
        variables = listOf(VariableJson("who", "STRING", JsonPrimitive("world"), askOnRun = true, prompt = "Who?")),
    )

    private val proposal = existing.copy(
        name = "New",
        description = "New description",
        author = null,
        icon = null,
        iconColor = null,
        tags = emptyList(),
        enabled = false,
        createdAt = "2026-12-20T00:00:00Z",
        updatedAt = "2026-12-20T00:00:00Z",
        triggers = listOf(TriggerJson("t1", "BOOT", JsonObject(emptyMap()))),
        triggerLogic = "ALL",
        conditions = emptyList(),
        actions = listOf(ActionJson("a1", "TOAST", JsonObject(mapOf("message" to JsonPrimitive("x"))), order = 0, enabled = true)),
        variables = emptyList(),
    )

    @Test
    fun `what the assistant sets comes from the proposal`() {
        val merged = FlowEditMerge.apply(existing, proposal)

        assertEquals("New", merged.name)
        assertEquals("New description", merged.description)
        assertEquals("ALL", merged.triggerLogic)
        assertEquals(proposal.triggers, merged.triggers)
        assertEquals(proposal.actions, merged.actions)
        assertEquals(proposal.updatedAt, merged.updatedAt)
    }

    @Test
    fun `everything the assistant cannot set is kept from the stored flow`() {
        val merged = FlowEditMerge.apply(existing, proposal)

        assertEquals(existing.id, merged.id)
        assertEquals(existing.author, merged.author)
        assertEquals(existing.icon, merged.icon)
        assertEquals(existing.iconColor, merged.iconColor)
        assertEquals(existing.tags, merged.tags)
        assertEquals(existing.createdAt, merged.createdAt)
        assertEquals(existing.conditions, merged.conditions)
        assertEquals(existing.variables, merged.variables)
        assertEquals(existing.schemaVersion, merged.schemaVersion)
    }

    @Test
    fun `an icon or colour the assistant does set wins`() {
        val merged = FlowEditMerge.apply(existing, proposal.copy(icon = "alarm", iconColor = "#FFE5484D"))

        assertEquals("alarm", merged.icon)
        assertEquals("#FFE5484D", merged.iconColor)
    }
}
