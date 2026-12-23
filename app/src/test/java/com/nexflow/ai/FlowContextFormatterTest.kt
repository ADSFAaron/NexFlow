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

import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FlowContextFormatterTest {

    private fun flow(conditions: List<Condition>) = Flow(
        id = "f1",
        schemaVersion = 2,
        name = "Morning",
        description = "",
        author = null,
        tags = emptyList(),
        enabled = false,
        createdAt = 0,
        updatedAt = 0,
        triggers = emptyList(),
        triggerLogic = TriggerLogic.ANY,
        conditions = conditions,
        actions = emptyList(),
        variables = emptyList(),
    )

    @Test
    fun `conditions are only counted, never described, and the model is told it cannot change them`() {
        val text = FlowContextFormatter.format(
            flow(
                listOf(
                    Condition("c1", "WIFI_CONNECTED", JsonObject(mapOf("ssid" to JsonPrimitive("HomeNetwork"))), negate = false),
                ),
            ),
        )

        assertTrue("1 flow-level condition(s)" in text, text)
        assertTrue("cannot see or change" in text, text)
        assertFalse("HomeNetwork" in text, "what a condition checks must not be sent")
    }

    @Test
    fun `the flow's current icon and colour are shown by the names the assistant may send back`() {
        // "car" is an old pre-catalog name; the model is shown, and so will echo, the real key.
        val text = FlowContextFormatter.format(flow(emptyList()).copy(icon = "car", iconColor = "#FF3E63DD"))

        assertTrue("icon: directions_car" in text, text)
        assertTrue("icon_color: blue" in text, text)
    }

    @Test
    fun `an icon or colour the picker could not have produced is not mentioned`() {
        val text = FlowContextFormatter.format(flow(emptyList()).copy(icon = "Bolt", iconColor = "#FF123456"))

        assertFalse("icon:" in text, text)
        assertFalse("icon_color:" in text, text)
    }

    @Test
    fun `a flow without conditions says nothing about them`() {
        assertFalse("conditions:" in FlowContextFormatter.format(flow(emptyList())))
    }
}
