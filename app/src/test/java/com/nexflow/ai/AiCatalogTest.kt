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

import android.content.Context
import com.nexflow.FlavorFeatures
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.common.FlowIcons
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import io.mockk.every
import io.mockk.mockk
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * The system instruction is generated from the same catalogs the editor uses, so every
 * type the user can pick manually must also be described to Gemini.
 */
class AiCatalogTest {

    private val context = mockk<Context> {
        every { getString(any()) } returns "x"
        every { getString(any(), *anyVararg()) } returns "x"
    }

    @Test
    fun `every icon the prompt recommends exists, and none is listed twice`() {
        val missing = AiCatalog.COMMON_ICON_KEYS.filter { FlowIcons.canonicalKey(it) != it }

        assertTrue(missing.isEmpty(), "recommended icons the app does not have: $missing")
        assertEquals(AiCatalog.COMMON_ICON_KEYS.size, AiCatalog.COMMON_ICON_KEYS.toSet().size)
    }

    @Test
    fun `system instruction tells the model the colours it may use and the icons it may name`() {
        val instruction = AiCatalog.systemInstruction(context)

        FlowIcons.colorNames.forEach { assertTrue(it in instruction, "colour $it missing") }
        assertTrue("directions_car" in instruction)
    }

    @Test
    fun `a draft built in the chat keeps its look only if the model repeats it`() {
        // Found on a real phone: asked to "make it red", the model resent the draft without its
        // icon, and a draft has no saved flow for the app to merge it with. Only a flow the
        // user opened from their saved ones is kept by the app.
        val instruction = AiCatalog.systemInstruction(context)

        assertTrue("repeat the same icon and icon_color" in instruction)
        assertTrue("only for a saved flow" in instruction.lowercase())
    }

    @Test
    fun `create_flow offers icon and icon_color, with the colours as the only choices`() {
        val schema = AiTools.tools().single().functionDeclarations.first { it.name == AiTools.CREATE_FLOW }.parameters!!
        val properties = schema["properties"]!!.jsonObject

        assertTrue("icon" in properties)
        val colours = properties["icon_color"]!!.jsonObject["enum"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertEquals(FlowIcons.colorNames, colours)
        // Optional: a revision omits them to keep what the flow has.
        val required = schema["required"]!!.jsonArray.map { it.jsonPrimitive.content }
        assertFalse("icon" in required || "icon_color" in required)
    }

    @TestFactory
    fun `system instruction lists every visible trigger and action type`(): List<DynamicTest> {
        val instruction = AiCatalog.systemInstruction(context)
        val visible =
            TriggerType.entries.filter { it !in FlavorFeatures.hiddenTriggerTypes }.map { it.name } +
                ActionType.entries.filter { it !in FlavorFeatures.hiddenActionTypes }.map { it.name }
        return visible.map { name ->
            DynamicTest.dynamicTest(name) {
                assertTrue("- $name:" in instruction, "$name missing from system instruction")
            }
        }
    }

    // Flavor-hidden types (e.g. SMS on play) must not be described to Gemini, or it could
    // build flows the picker itself refuses to show.
    @TestFactory
    fun `system instruction omits flavor-hidden types`(): List<DynamicTest> {
        val instruction = AiCatalog.systemInstruction(context)
        val hidden =
            FlavorFeatures.hiddenTriggerTypes.map { it.name } +
                FlavorFeatures.hiddenActionTypes.map { it.name }
        return hidden.map { name ->
            DynamicTest.dynamicTest(name) {
                assertFalse("- $name:" in instruction, "$name is flavor-hidden but appears in the instruction")
            }
        }
    }

    @Test
    fun `dropdown options and slider ranges appear in the instruction`() {
        val instruction = AiCatalog.systemInstruction(context)
        // WIFI_TOGGLE state dropdown
        assertTrue("state:enum[ON|OFF|TOGGLE]" in instruction)
        // DELAY unit slider with per-unit ranges
        assertTrue("duration_unit:enum[MS(0..60000)|SEC(0..3600)]" in instruction)
    }

    @TestFactory
    fun `every capturable field has a spec so Gemini knows its key`(): List<DynamicTest> {
        val allInfos =
            TriggerType.entries.map { it.name to it.info(context).fields } +
                ActionType.entries.map { it.name to it.info(context).fields }
        return allInfos.map { (name, fields) ->
            DynamicTest.dynamicTest(name) {
                val specKeys = fields.mapNotNull { AiCatalog.fieldSpec(it) }
                AiCatalog.capturableKeys(fields).forEach { key ->
                    assertTrue(
                        specKeys.any { key in it },
                        "$name: capturable key \"$key\" has no field spec",
                    )
                }
            }
        }
    }

    @Test
    fun `capturableKeys includes both keys of a UnitSlider and skips display-only fields`() {
        val fields = ActionType.DELAY.info(context).fields
        assertEquals(setOf("duration_value", "duration_unit"), AiCatalog.capturableKeys(fields))

        val displayOnly = listOf(
            ConfigField.CurrentLocationButton(latKey = "lat", lngKey = "lng"),
            ConfigField.InfoText("note", "x", body = "x"),
        )
        assertTrue(AiCatalog.capturableKeys(displayOnly).isEmpty())
    }

    // Without the label/package companions the mapper rejects them as unknown keys, so a
    // shortcut Gemini resolved correctly would still fail validation.
    @Test
    fun `LAUNCH_SHORTCUT exposes all three shortcut keys and points at the lookup tool`() {
        val fields = ActionType.LAUNCH_SHORTCUT.info(context).fields
        assertEquals(
            setOf("intent_uri", "label", "package_name"),
            AiCatalog.capturableKeys(fields),
        )
        assertTrue(AiTools.SEARCH_APP_SHORTCUTS in AiCatalog.systemInstruction(context))
    }

    @Test
    fun `allowedValues resolves dropdowns, toggles and unit sliders`() {
        val wifi = ActionType.WIFI_TOGGLE.info(context).fields
        assertEquals(setOf("ON", "OFF", "TOGGLE"), AiCatalog.allowedValues(wifi, "state"))

        val delay = ActionType.DELAY.info(context).fields
        assertEquals(setOf("MS", "SEC"), AiCatalog.allowedValues(delay, "duration_unit"))
        assertNull(AiCatalog.allowedValues(delay, "duration_value"))

        assertNull(AiCatalog.allowedValues(ActionType.TOAST.info(context).fields, "message"))
    }

    @Test
    fun `numericRange resolves sliders and ignores free-form fields`() {
        val slider = ConfigField.Slider("level", "x", min = 0, max = 100)
        assertEquals(0..100, AiCatalog.numericRange(listOf(slider), "level"))
        assertNull(AiCatalog.numericRange(ActionType.TOAST.info(context).fields, "message"))
    }
}
