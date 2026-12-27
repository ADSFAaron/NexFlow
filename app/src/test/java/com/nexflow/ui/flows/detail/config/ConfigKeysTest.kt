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
package com.nexflow.ui.flows.detail.config

import android.content.Context
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.TriggerType
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * Covers every trigger, condition and action type selectable in the Flows UI: each must expose
 * valid picker metadata and a usable summary, and write the config keys that the interpreter,
 * handlers and evaluators read at runtime.
 */
class ConfigKeysTest {

    // Catalog strings come from resources; a mocked Context returns a non-blank placeholder so
    // structural assertions still hold without Robolectric.
    private val context = mockk<Context> {
        every { getString(any()) } returns "x"
        every { getString(any(), *anyVararg()) } returns "x"
    }

    // ===== Triggers =====

    @TestFactory
    fun `every trigger type has valid picker metadata`(): List<DynamicTest> =
        TriggerType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                val info = type.info(context)
                assertTrue(info.label.isNotBlank(), "$type label must not be blank")
                assertTrue(info.description.isNotBlank(), "$type description must not be blank")

                val inputKeys = info.fields.filter { it.capturesInput() }.map { it.key }
                assertEquals(
                    inputKeys.size, inputKeys.distinct().size,
                    "$type has duplicate field keys: $inputKeys",
                )
                info.fields.forEach { field ->
                    assertTrue(field.key.isNotBlank(), "$type has a field with blank key")
                    assertTrue(field.label.isNotBlank(), "$type field ${field.key} has blank label")
                }
            }
        }

    @TestFactory
    fun `trigger summary handles empty and filled configs`(): List<DynamicTest> =
        TriggerType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                // Unconfigured triggers must still render a placeholder summary
                assertTrue(
                    type.configSummary(context, emptyMap()).isNotBlank(),
                    "$type summary for empty config must not be blank",
                )
                // A fully filled config must produce a non-blank summary too
                val filled = sampleConfig(type.info(context).fields)
                assertTrue(
                    type.configSummary(context, filled).isNotBlank(),
                    "$type summary for filled config must not be blank",
                )
            }
        }

    @Test
    fun `time trigger fields match TimeTriggerHandler contract`() {
        val keys = TriggerType.TIME.info(context).fields.map { it.key }
        // TimeTriggerHandler reads "time", "repeat" and (for CUSTOM) "days"
        assertTrue("time" in keys)
        assertTrue("repeat" in keys)
        assertTrue("days" in keys)
    }

    @Test
    fun `geofence trigger exposes coordinates radius and event`() {
        val keys = TriggerType.GEOFENCE.info(context).fields.flatMap {
            if (it is ConfigField.CurrentLocationButton) listOf(it.latKey, it.lngKey) else listOf(it.key)
        }
        listOf("lat", "lng", "radius_m", "event").forEach { expected ->
            assertTrue(expected in keys, "GEOFENCE is missing field '$expected'")
        }
    }

    @Test
    fun `every preselected value is one the field can show`() {
        val fields = TriggerType.entries.flatMap { it.info(context).fields } +
            ConditionType.entries.flatMap { it.info(context).fields } +
            ActionType.entries.flatMap { it.info(context).fields }
        fields.forEach { field ->
            when (field) {
                is ConfigField.Dropdown ->
                    assertTrue(field.options.any { it.first == field.default }, "${field.key}: ${field.default}")
                is ConfigField.Slider ->
                    assertTrue(field.default in field.min..field.max, "${field.key}: ${field.default}")
                is ConfigField.UnitSlider -> listOf(
                    field.defaultUnit to field.default,
                    field.initialUnit to field.initial,
                ).forEach { (unit, value) ->
                    val def = field.units.single { it.id == unit }
                    assertTrue(value in def.min..def.max, "${field.key}: $value $unit")
                }
                else -> Unit
            }
        }
    }

    // ===== Conditions =====

    @TestFactory
    fun `every condition type has valid picker metadata`(): List<DynamicTest> =
        ConditionType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                val info = type.info(context)
                assertTrue(info.label.isNotBlank(), "$type label must not be blank")
                assertTrue(info.description.isNotBlank(), "$type description must not be blank")

                val inputKeys = info.fields.filter { it.capturesInput() }.map { it.key }
                assertEquals(
                    inputKeys.size, inputKeys.distinct().size,
                    "$type has duplicate field keys: $inputKeys",
                )
                info.fields.forEach { field ->
                    assertTrue(field.key.isNotBlank(), "$type has a field with blank key")
                    assertTrue(field.label.isNotBlank(), "$type field ${field.key} has blank label")
                }
            }
        }

    @TestFactory
    fun `every condition type offers the negate toggle`(): List<DynamicTest> =
        ConditionType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                // Without it, `negate` would be unreachable from the editor even though the
                // schema, the gate and the importer all honour it.
                assertTrue(
                    type.info(context).fields.any { it.key == NEGATE_KEY },
                    "$type is missing the $NEGATE_KEY toggle",
                )
            }
        }

    @TestFactory
    fun `condition summary handles empty and filled configs`(): List<DynamicTest> =
        ConditionType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                assertTrue(
                    type.configSummary(context, emptyMap()).isNotBlank(),
                    "$type summary for empty config must not be blank",
                )
                val filled = sampleConfig(type.info(context).fields)
                assertTrue(
                    type.configSummary(context, filled, negate = true).isNotBlank(),
                    "$type summary for filled config must not be blank",
                )
            }
        }

    @Test
    fun `condition fields match what each evaluator reads`() {
        fun keys(type: ConditionType) = type.info(context).fields.map { it.key }

        assertTrue(keys(ConditionType.TIME_RANGE).containsAll(listOf("start", "end")))
        assertTrue("days" in keys(ConditionType.DAY_OF_WEEK))
        assertTrue(keys(ConditionType.BATTERY_LEVEL).containsAll(listOf("direction", "level")))
        assertTrue("state" in keys(ConditionType.CHARGING))
        assertTrue(keys(ConditionType.WIFI_CONNECTED).containsAll(listOf("state", "ssid")))
        assertTrue(keys(ConditionType.BLUETOOTH_CONNECTED).containsAll(listOf("state", "device_name")))
        assertTrue("state" in keys(ConditionType.SCREEN_STATE))
        assertTrue("expression" in keys(ConditionType.EXPRESSION))
    }

    @Test
    fun `condition type ids survive a round trip through the schema string`() {
        // Condition.type is stored as a plain string; a rename that broke this would turn every
        // saved condition into an unsupported one and stop those flows dead.
        ConditionType.entries.forEach { type ->
            assertEquals(type, ConditionType.fromId(type.name))
        }
        assertEquals(ConditionType.TIME_RANGE, ConditionType.fromId(" time_range "))
        assertEquals(null, ConditionType.fromId("NOT_A_CONDITION"))
    }

    // ===== Actions =====

    @TestFactory
    fun `every action type has valid picker metadata`(): List<DynamicTest> =
        ActionType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                val info = type.info(context)
                assertTrue(info.label.isNotBlank(), "$type label must not be blank")
                assertTrue(info.description.isNotBlank(), "$type description must not be blank")

                val inputKeys = info.fields.filter { it.capturesInput() }.map { it.key }
                assertEquals(
                    inputKeys.size, inputKeys.distinct().size,
                    "$type has duplicate field keys: $inputKeys",
                )
                info.fields.forEach { field ->
                    assertTrue(field.key.isNotBlank(), "$type has a field with blank key")
                    assertTrue(field.label.isNotBlank(), "$type field ${field.key} has blank label")
                }
            }
        }

    @TestFactory
    fun `action summary handles empty and filled configs`(): List<DynamicTest> =
        ActionType.entries.map { type ->
            DynamicTest.dynamicTest(type.name) {
                assertTrue(
                    type.configSummary(context, emptyMap()).isNotBlank(),
                    "$type summary for empty config must not be blank",
                )
                val filled = sampleConfig(type.info(context).fields)
                assertTrue(
                    type.configSummary(context, filled).isNotBlank(),
                    "$type summary for filled config must not be blank",
                )
            }
        }

    @Test
    fun `if block exposes the expression key read by the interpreter`() {
        val keys = ActionType.IF_BLOCK.info(context).fields.map { it.key }
        assertTrue("expression" in keys, "IF_BLOCK must expose an 'expression' field")
    }

    @Test
    fun `repeat block exposes the count key read by the interpreter`() {
        val keys = ActionType.REPEAT_BLOCK.info(context).fields.map { it.key }
        assertTrue("count" in keys, "REPEAT_BLOCK must expose a 'count' field")
    }

    @Test
    fun `set variable exposes the keys read by the interpreter`() {
        val keys = ActionType.SET_VARIABLE.info(context).fields.map { it.key }
        assertTrue("variable_name" in keys, "SET_VARIABLE must expose 'variable_name'")
        assertTrue("value" in keys, "SET_VARIABLE must expose 'value'")
    }

    @Test
    fun `launch shortcut exposes the keys read by its executor`() {
        val picker = ActionType.LAUNCH_SHORTCUT.info(context).fields
            .filterIsInstance<ConfigField.ShortcutPicker>()
            .single()
        assertEquals("intent_uri", picker.key, "executor reads the intent from 'intent_uri'")
        assertEquals("label", picker.labelKey, "executor and summary read the label from 'label'")
    }

    @Test
    fun `block markers need no configuration`() {
        listOf(ActionType.ELSE_BLOCK, ActionType.END_IF, ActionType.END_REPEAT).forEach { type ->
            assertTrue(
                type.info(context).fields.isEmpty(),
                "$type is a block marker and must not require configuration",
            )
        }
    }
}
