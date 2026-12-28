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

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.add
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FlowDraftMapperTest {

    private val uuidRegex =
        Regex("^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$")

    private fun validArgs(
        actions: List<Pair<String, JsonObject>> = listOf(
            "TOAST" to buildJsonObject { put("message", "hi") },
        ),
    ): JsonObject = buildJsonObject {
        put("name", "Test flow")
        put("description", "A test")
        put("trigger_logic", "ANY")
        putJsonArray("triggers") {
            add(
                buildJsonObject {
                    put("type", "MANUAL")
                    put("config", buildJsonObject { })
                },
            )
        }
        putJsonArray("actions") {
            actions.forEach { (type, config) ->
                add(
                    buildJsonObject {
                        put("type", type)
                        put("config", config)
                    },
                )
            }
        }
    }

    @Test
    fun `valid args produce a schema-valid disabled flow with injected ids`() {
        val result = FlowDraftMapper.fromArgs(validArgs())

        assertTrue(result.isValid, "expected valid draft, got: ${result.errors}")
        assertNotNull(result.flow)
        val flow = result.flow!!
        assertFalse(flow.enabled, "AI-generated flows must be saved disabled")
        assertEquals(2, flow.schemaVersion)
        assertTrue(uuidRegex.matches(flow.id), "flow id must be a v4 UUID, was ${flow.id}")
        flow.triggers.forEach { assertTrue(uuidRegex.matches(it.id)) }
        flow.actions.forEachIndexed { i, action ->
            assertTrue(uuidRegex.matches(action.id))
            assertEquals(i, action.order, "action order must be its list index")
            assertTrue(action.enabled)
        }
        assertTrue(flow.createdAt.isNotBlank())
        assertEquals(flow.createdAt, flow.updatedAt)
    }

    @Test
    fun `config given as a JSON-encoded string is accepted`() {
        val args = buildJsonObject {
            put("name", "Str config")
            putJsonArray("triggers") {
                add(buildJsonObject { put("type", "MANUAL") })
            }
            putJsonArray("actions") {
                add(
                    buildJsonObject {
                        put("type", "TOAST")
                        put("config", """{"message":"hi"}""")
                    },
                )
            }
        }
        val result = FlowDraftMapper.fromArgs(args)
        assertTrue(result.isValid, "expected valid draft, got: ${result.errors}")
        assertEquals("\"hi\"", result.flow!!.actions[0].config["message"].toString())
    }

    @Test
    fun `an action sent back as disabled stays disabled, and one without the flag runs`() {
        val args = buildJsonObject {
            put("name", "Keeps switches")
            putJsonArray("triggers") { add(buildJsonObject { put("type", "MANUAL") }) }
            putJsonArray("actions") {
                add(buildJsonObject { put("type", "TOAST"); put("config", """{"message":"a"}"""); put("enabled", false) })
                add(buildJsonObject { put("type", "TOAST"); put("config", """{"message":"b"}""") })
                add(buildJsonObject { put("type", "TOAST"); put("config", """{"message":"c"}"""); put("enabled", true) })
            }
        }

        val flow = FlowDraftMapper.fromArgs(args).also { assertTrue(it.isValid, "${it.errors}") }.flow!!

        assertEquals(listOf(false, true, true), flow.actions.map { it.enabled })
    }

    private fun withLook(icon: String? = null, color: String? = null): JsonObject {
        val base = validArgs()
        return buildJsonObject {
            base.forEach { (k, v) -> put(k, v) }
            icon?.let { put("icon", it) }
            color?.let { put("icon_color", it) }
        }
    }

    @Test
    fun `an icon and a colour from the assistant end up on the flow`() {
        val flow = FlowDraftMapper.fromArgs(withLook(icon = "directions_car", color = "blue"))
            .also { assertTrue(it.isValid, "${it.errors}") }.flow!!

        assertEquals("directions_car", flow.icon)
        assertEquals("#FF3E63DD", flow.iconColor, "stored as the palette's hex, not as the name")
    }

    @Test
    fun `a colour name is matched whatever its case, and no look at all stays null`() {
        assertEquals("#FFE5484D", FlowDraftMapper.fromArgs(withLook(color = " RED ")).flow!!.iconColor)

        val plain = FlowDraftMapper.fromArgs(validArgs()).flow!!
        assertEquals(null, plain.icon)
        assertEquals(null, plain.iconColor)
    }

    @Test
    fun `an old pre-catalog icon name is accepted as the key it stands for`() {
        val flow = FlowDraftMapper.fromArgs(withLook(icon = "car")).also { assertTrue(it.isValid, "${it.errors}") }.flow!!

        assertEquals("directions_car", flow.icon)
    }

    @Test
    fun `an unknown icon is an error that offers real ones, so the repair takes one round`() {
        val result = FlowDraftMapper.fromArgs(withLook(icon = "pizza"))

        assertFalse(result.isValid)
        val error = result.errors.single { it.startsWith("icon:") }
        assertTrue("local_pizza" in error, "should suggest what \"pizza\" probably meant: $error")
    }

    @Test
    fun `an icon with nothing like it still gets told how to name one`() {
        val error = FlowDraftMapper.fromArgs(withLook(icon = "zzzzqqqq")).errors.single { it.startsWith("icon:") }

        assertTrue("snake_case" in error, error)
    }

    @Test
    fun `an unknown colour is an error listing the valid ones`() {
        val result = FlowDraftMapper.fromArgs(withLook(color = "chartreuse"))

        assertFalse(result.isValid)
        val error = result.errors.single { it.startsWith("icon_color:") }
        assertTrue("blue" in error && "gray" in error, error)
    }

    @Test
    fun `unknown action type is an error listing valid types`() {
        val result = FlowDraftMapper.fromArgs(
            validArgs(actions = listOf("FROBNICATE" to buildJsonObject { })),
        )
        assertFalse(result.isValid)
        assertTrue(result.errors.any { "unknown action type \"FROBNICATE\"" in it })
        assertTrue(result.errors.any { "TOAST" in it }, "error must list valid types for repair")
    }

    @Test
    fun `a package name has to be installed, wherever the catalog asks for one`() {
        val openApp = listOf("OPEN_APP" to buildJsonObject { put("package_name", "com.made.up") })
        val shortcut = listOf(
            "LAUNCH_SHORTCUT" to buildJsonObject {
                put("intent_uri", "intent:#Intent;end")
                put("label", "Pay")
                put("package_name", "com.made.up")
            },
        )

        listOf(openApp, shortcut).forEach { actions ->
            val rejected = FlowDraftMapper.fromArgs(validArgs(actions = actions), isInstalled = { false })
            assertTrue(rejected.errors.any { "com.made.up" in it && "not installed" in it }, "$rejected")
            assertTrue(FlowDraftMapper.fromArgs(validArgs(actions = actions), isInstalled = { true }).isValid)
        }
    }

    @Test
    fun `an empty optional package is left alone`() {
        val toast = listOf("NOTIFICATION" to buildJsonObject { put("title", "t"); put("tap_package", "") })

        assertTrue(FlowDraftMapper.fromArgs(validArgs(actions = toast), isInstalled = { false }).isValid)
    }

    @Test
    fun `an answer can only go into a named flow variable`() {
        fun draft(target: String) = FlowDraftMapper.fromArgs(
            validArgs(actions = listOf("ASK_INPUT" to buildJsonObject { put("output_variable", target) })),
            knownGlobals = setOf("counter"),
        )

        assertTrue(draft("name").isValid, "got: ${draft("name").errors}")
        assertTrue(draft("g:counter").errors.any { "output_variable" in it })
        assertTrue(draft(" ").errors.any { "output_variable" in it })
    }

    @Test
    fun `writing an undeclared global is an error, a declared one and a local are fine`() {
        val setGlobal = listOf(
            "SET_VARIABLE" to buildJsonObject { put("variable_name", "g:counter"); put("value", "1") },
        )

        val undeclared = FlowDraftMapper.fromArgs(validArgs(actions = setGlobal))
        assertFalse(undeclared.isValid)
        assertTrue(
            undeclared.errors.any { "g:counter" in it && "does not exist" in it },
            "error must name the global so Gemini can repair it, got: ${undeclared.errors}",
        )

        val declared = FlowDraftMapper.fromArgs(
            validArgs(actions = setGlobal),
            knownGlobals = setOf("counter"),
        )
        assertTrue(declared.isValid, "expected valid draft, got: ${declared.errors}")

        val local = FlowDraftMapper.fromArgs(
            validArgs(
                actions = listOf(
                    "SET_VARIABLE" to buildJsonObject { put("variable_name", "counter"); put("value", "1") },
                ),
            ),
        )
        assertTrue(local.isValid, "a local variable may be created on the fly, got: ${local.errors}")
    }

    @Test
    fun `unknown config key is an error naming the allowed keys`() {
        val result = FlowDraftMapper.fromArgs(
            validArgs(actions = listOf("TOAST" to buildJsonObject { put("msg", "hi") })),
        )
        assertFalse(result.isValid)
        assertTrue(result.errors.any { "unknown key \"msg\"" in it && "message" in it })
    }

    @Test
    fun `enum config value outside the allowed set is an error`() {
        val result = FlowDraftMapper.fromArgs(
            validArgs(actions = listOf("WIFI_TOGGLE" to buildJsonObject { put("state", "MAYBE") })),
        )
        assertFalse(result.isValid)
        assertTrue(result.errors.any { "invalid value \"MAYBE\"" in it && "TOGGLE" in it })
    }

    @Test
    fun `missing name, triggers or actions are errors`() {
        val result = FlowDraftMapper.fromArgs(buildJsonObject { })
        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.startsWith("name:") })
        assertTrue(result.errors.any { it.startsWith("triggers:") })
        assertTrue(result.errors.any { it.startsWith("actions:") })
    }

    @Test
    fun `invalid trigger_logic is an error`() {
        val args = buildJsonObject {
            validArgs().forEach { (k, v) -> if (k != "trigger_logic") put(k, v) }
            put("trigger_logic", "SOMETIMES")
        }
        val result = FlowDraftMapper.fromArgs(args)
        assertTrue(result.errors.any { "trigger_logic" in it })
    }

    @Test
    fun `unbalanced IF block fails schema validation`() {
        val result = FlowDraftMapper.fromArgs(
            validArgs(
                actions = listOf(
                    "IF_BLOCK" to buildJsonObject { },
                    "TOAST" to buildJsonObject { put("message", "hi") },
                ),
            ),
        )
        assertFalse(result.isValid, "IF_BLOCK without END_IF must not validate")
    }

    @Test
    fun `menu markers must be balanced`() {
        val orphanCase = FlowDraftMapper.fromArgs(
            validArgs(actions = listOf("MENU_CASE" to buildJsonObject { })),
        )
        assertTrue(orphanCase.errors.any { "MENU_CASE outside" in it })

        val unclosed = FlowDraftMapper.fromArgs(
            validArgs(
                actions = listOf(
                    "SHOW_MENU" to buildJsonObject { },
                    "MENU_CASE" to buildJsonObject { },
                ),
            ),
        )
        assertTrue(unclosed.errors.any { "unclosed SHOW_MENU" in it })
    }

    @Test
    fun `lowercase type names are normalized`() {
        val args = buildJsonObject {
            put("name", "Case test")
            putJsonArray("triggers") {
                add(buildJsonObject { put("type", "manual") })
            }
            putJsonArray("actions") {
                add(
                    buildJsonObject {
                        put("type", "toast")
                        put("config", buildJsonObject { put("message", "hi") })
                    },
                )
            }
        }
        val result = FlowDraftMapper.fromArgs(args)
        assertTrue(result.isValid, "expected valid draft, got: ${result.errors}")
        assertEquals("TOAST", result.flow!!.actions[0].type)
    }
}
