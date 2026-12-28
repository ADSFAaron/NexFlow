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
package com.nexflow.ui.common

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** What finds a flow, in what order, and which trigger types get a chip. */
class FlowSearchTest {

    private fun flow(
        id: String,
        name: String = id,
        description: String = "",
        triggers: List<TriggerType> = listOf(TriggerType.MANUAL),
        triggerConfig: Map<String, String> = emptyMap(),
        actions: List<Pair<ActionType, Map<String, String>>> = emptyList(),
    ) = Flow(
        id = id, schemaVersion = 2, name = name, description = description, author = null, tags = emptyList(),
        enabled = true, createdAt = 0L, updatedAt = 0L,
        triggers = triggers.mapIndexed { i, type -> Trigger("$id-t$i", type, triggerConfig) },
        triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = actions.mapIndexed { i, (type, config) -> Action("$id-a$i", type, config, i, true) },
        variables = emptyList(),
    )

    private val labels = mapOf(
        TriggerType.MANUAL to "Manual",
        TriggerType.NFC_TAG to "NFC tag",
        TriggerType.TIME to "Time",
        TriggerType.WIFI to "Wi-Fi",
        TriggerType.SCREEN to "Screen",
    )

    private fun entry(flow: Flow, steps: List<String> = emptyList(), apps: List<String> = emptyList()) =
        FlowSearchEntry(flow, flow.triggers.map { it.type to labels.getValue(it.type) }, steps, apps)

    private fun ids(matches: List<FlowMatch>) = matches.map { it.flow.id }

    @Test
    fun `a flow is found by its trigger though its name does not say it`() {
        val entries = listOf(
            entry(flow("lights", "到家開燈", triggers = listOf(TriggerType.NFC_TAG))),
            entry(flow("morning", "Morning", triggers = listOf(TriggerType.TIME))),
        )

        assertEquals(listOf("lights"), ids(FlowSearch.filter(entries, "nfc", null)))
        // A Chinese or Japanese keyboard types these full-width.
        assertEquals(listOf("lights"), ids(FlowSearch.filter(entries, "ＮＦＣ", null)))
    }

    @Test
    fun `name matches come first, then description or trigger, then the rest, keeping their order`() {
        val entries = listOf(
            entry(flow("step-1"), steps = listOf("Wi-Fi")),
            entry(flow("trigger", triggers = listOf(TriggerType.WIFI))),
            entry(flow("step-2"), steps = listOf("Wi-Fi")),
            entry(flow("described", description = "turns wifi off")),
            entry(flow("name", name = "Wifi at home")),
        )

        assertEquals(
            listOf("name", "trigger", "described", "step-1", "step-2"),
            ids(FlowSearch.filter(entries, "wifi", null)),
        )
    }

    @Test
    fun `every word has to be found somewhere`() {
        val entries = listOf(
            entry(flow("both", triggers = listOf(TriggerType.NFC_TAG)), steps = listOf("Bluetooth")),
            entry(flow("one", triggers = listOf(TriggerType.NFC_TAG))),
        )

        assertEquals(listOf("both"), ids(FlowSearch.filter(entries, "nfc bluetooth", null)))
    }

    @Test
    fun `a trigger type narrows the list, together with the query`() {
        val entries = listOf(
            entry(flow("a", "Desk", triggers = listOf(TriggerType.NFC_TAG))),
            entry(flow("b", "Desk", triggers = listOf(TriggerType.TIME))),
            entry(flow("c", "Car", triggers = listOf(TriggerType.TIME, TriggerType.NFC_TAG))),
        )

        assertEquals(listOf("a", "c"), ids(FlowSearch.filter(entries, "", TriggerType.NFC_TAG)))
        assertEquals(listOf("a"), ids(FlowSearch.filter(entries, "desk", TriggerType.NFC_TAG)))
    }

    @Test
    fun `the reason names what the card does not show, and nothing otherwise`() {
        val entries = listOf(entry(flow("a", "Desk"), steps = listOf("Send notification", "Delay"), apps = listOf("LINE")))

        assertNull(FlowSearch.filter(entries, "desk", null).single().reason)
        assertEquals("Send notification", FlowSearch.filter(entries, "notification", null).single().reason)
        assertEquals("LINE", FlowSearch.filter(entries, "desk line", null).single().reason)
    }

    @Test
    fun `a trigger past the two on the card is named, unless the filter puts it on the card`() {
        val entries = listOf(
            entry(flow("a", triggers = listOf(TriggerType.TIME, TriggerType.SCREEN, TriggerType.NFC_TAG))),
        )

        assertEquals("NFC tag", FlowSearch.filter(entries, "nfc", null).single().reason)
        assertNull(FlowSearch.filter(entries, "nfc", TriggerType.NFC_TAG).single().reason)
    }

    @Test
    fun `the trigger being filtered by is named first on the card`() {
        val triggers = flow("a", triggers = listOf(TriggerType.TIME, TriggerType.SCREEN, TriggerType.NFC_TAG)).triggers

        assertEquals(
            listOf(TriggerType.NFC_TAG, TriggerType.TIME),
            FlowSearch.cardTriggers(triggers, TriggerType.NFC_TAG).map { it.type },
        )
        assertEquals(
            listOf(TriggerType.TIME, TriggerType.SCREEN),
            FlowSearch.cardTriggers(triggers, null).map { it.type },
        )
    }

    @Test
    fun `only settings that name an app are read`() {
        val flow = flow(
            "a",
            triggers = listOf(TriggerType.NOTIFICATION_RECEIVED),
            triggerConfig = mapOf("package_name" to "jp.naver.line.android", "keyword" to "com.secret.keyword"),
            actions = listOf(
                ActionType.SEND_SMS to mapOf("number" to "0912345678", "message" to "hello"),
                ActionType.LAUNCH_SHORTCUT to mapOf(
                    "intent_uri" to "intent:#Intent;component=com.example.maps/.Go;end",
                ),
                ActionType.NOTIFICATION to mapOf("tap_action" to "OPEN_APP", "tap_package" to "com.example.tap"),
                // Picked once, then changed to do nothing: the old choice is still stored.
                ActionType.NOTIFICATION to mapOf("tap_action" to "NONE", "tap_package" to "com.example.stale"),
                ActionType.OPEN_URL to mapOf("url" to "https://example.com/;package=not.an.app;"),
            ),
        )

        assertEquals(
            setOf("jp.naver.line.android", "com.example.maps", "com.example.tap"),
            FlowSearch.packagesOf(flow),
        )
    }

    @Test
    fun `chips are the types that narrow the list, most used first and manual last`() {
        val flows = listOf(
            flow("a", triggers = listOf(TriggerType.MANUAL)),
            flow("b", triggers = listOf(TriggerType.MANUAL)),
            flow("c", triggers = listOf(TriggerType.MANUAL, TriggerType.NFC_TAG)),
            flow("d", triggers = listOf(TriggerType.TIME, TriggerType.TIME)),
            flow("e", triggers = listOf(TriggerType.NFC_TAG)),
            flow("f", triggers = listOf(TriggerType.TIME)),
            flow("g", triggers = listOf(TriggerType.WIFI)),
        )

        assertEquals(
            listOf(TriggerType.TIME, TriggerType.NFC_TAG, TriggerType.WIFI, TriggerType.MANUAL),
            FlowSearch.triggerChips(flows, null),
        )
    }

    @Test
    fun `a type every flow has gets no chip, and one type alone gets none`() {
        val allManual = listOf(
            flow("a"),
            flow("b", triggers = listOf(TriggerType.MANUAL, TriggerType.NFC_TAG)),
        )

        assertEquals(listOf(TriggerType.NFC_TAG), FlowSearch.triggerChips(allManual, null))
        assertEquals(emptyList<TriggerType>(), FlowSearch.triggerChips(listOf(flow("a"), flow("b")), null))
    }

    @Test
    fun `the selected type keeps its chip after its last flow is gone`() {
        val flows = listOf(flow("a"), flow("b"))

        assertEquals(listOf(TriggerType.NFC_TAG), FlowSearch.triggerChips(flows, TriggerType.NFC_TAG))
    }
}
