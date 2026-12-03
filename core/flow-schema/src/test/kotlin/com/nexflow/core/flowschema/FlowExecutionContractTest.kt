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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

class FlowExecutionContractTest {
    private val fixture: String
        get() = readFixture("v2-ui-tap.flow")

    private fun readFixture(name: String): String =
        checkNotNull(javaClass.getResourceAsStream("/flows/$name")).bufferedReader().use { it.readText() }

    private fun decode(text: String) = decodeFlowObject(Json.parseToJsonElement(text).jsonObject, version = 2)

    private fun validateFlowExecution(flow: FlowJson) = inspectFlowExecution(flow).errors

    @Test
    fun `disabled UI tap fixture preserves typed targets predicates and policy`() {
        val flow = decode(fixture)
        val action = flow.actions.single()
        assertEquals(false, flow.enabled)
        assertEquals(UiSession.AUTO, flow.execution?.uiSession)
        assertEquals(0L, flow.execution?.queueTimeoutMs)
        assertEquals(8_000L, action.policy?.timeoutMs)
        assertEquals(UiPredicate.ScreenUnlocked, action.policy?.preconditions?.last())
        val postcondition = action.policy?.postconditions?.single() as UiPredicate.TargetPresent
        assertEquals("Results", (postcondition.target.primary as Locator.Node).text?.value)
        assertEquals(emptyList<ValidationError>(), FlowSchemaValidator.validateContract(flow, flavor = "github", appVersion = "1.8.0"))
        assertEquals(flow.requirements, FlowCatalog.bundled.requirementsFor(flow))
        assertEquals(flow, decode(FlowSerializer.encode(flow)))
        assertTrue(FlowSerializer.decode(fixture).exceptionOrNull()?.message.orEmpty().startsWith("/schema_version"))
    }

    @Test
    fun `target may be omitted only when binding is pending`() {
        val flow = decode(fixture)
        val action = flow.actions.single().copy(config = JsonObject(emptyMap()))
        assertEquals(listOf("actions[0].config.target"), validateFlowExecution(flow.copy(actions = listOf(action))).map { it.field })
        val pendingFlow = decode(readFixture("v2-ui-tap-needs-binding.flow"))
        val pending = pendingFlow.actions.single()
        assertEquals(false, pendingFlow.enabled)
        assertEquals(action.id, pending.id)
        assertEquals(BindingStatus.NEEDS_BINDING, pending.origin?.bindingStatus)
        assertTrue(FlowSchemaValidator.validateContract(pendingFlow, flavor = "github", appVersion = "1.8.0").isEmpty())
        val malformed = pending.copy(config = JsonObject(mapOf("target" to JsonPrimitive("not-a-target"))))
        val invalid = validateFlowExecution(flow.copy(actions = listOf(malformed))).single()
        assertTrue(invalid.message.contains(".config/target: expected an object"))
    }

    @Test
    fun `UI ASSERT defaults to a single sample and rejects a nonzero stability window`() {
        val flow = decode(fixture)
        val tap = flow.actions.single()
        val assertion = tap.copy(type = "UI_ASSERT", config = JsonObject(emptyMap()))
        assertTrue(validateFlowExecution(flow.copy(actions = listOf(assertion))).isEmpty())
        val delayed = assertion.copy(policy = checkNotNull(assertion.policy).copy(stableMs = 200))
        val errors = validateFlowExecution(flow.copy(actions = listOf(delayed)))
        assertEquals(listOf("actions[0].policy.stable_ms"), errors.map { it.field })
    }

    @Test
    fun `alternatives cannot target a different window or package`() {
        val flow = decode(fixture)
        val action = flow.actions.single()
        val node = Locator.Node("com.nexflow.fixture")
        val target = TargetSpec(node, alternatives = listOf(node.copy(window = WindowKind.IME)))
        val config = JsonObject(mapOf("target" to Json.encodeToJsonElement(target)))
        val problems = validateFlowExecution(flow.copy(actions = listOf(action.copy(config = config))))
        assertEquals(listOf("actions[0].config.target.alternatives[0]"), problems.map { it.field })
    }

    @Test
    fun `v2 requirements detect a dishonest capability declaration and reject Play`() {
        val flow = decode(fixture)
        val declared = checkNotNull(flow.requirements)
        val incorrect = flow.copy(requirements = declared.copy(
            minAppVersion = "1.7.3",
            flavors = listOf("play"),
            capabilities = emptyList(),
        ))
        val errors = FlowSchemaValidator.validateContract(incorrect).map { it.field }
        assertEquals(listOf("requirements.min_app_version", "requirements.flavors", "requirements.capabilities"), errors)
        assertEquals(listOf("requirements.flavors"), FlowSchemaValidator.validateContract(flow, flavor = "play").map { it.field })
    }

    @Test
    fun `structured values reject quoted constants and unknown fields`() {
        val malformedRoot = fixture.replace("\"queue_timeout_ms\": 0", "\"queue_timeout_ms\": \"0\"")
        val error = assertThrows(IllegalArgumentException::class.java) { decode(malformedRoot) }
        assertTrue(error.message.orEmpty().startsWith("/execution/queue_timeout_ms"))

        val malformedTarget = fixture.replaceFirst("\"enabled\": true", "\"enabled\": \"true\"")
        val problems = validateFlowExecution(decode(malformedTarget))
        assertTrue(problems.single().message.contains("/primary/enabled: expected a boolean"))

        val malformedGuard = fixture.replace("\"kind\": \"SCREEN_UNLOCKED\"", "\"kind\": \"SCREEN_UNLOCKED\", \"unexpected\": true")
        assertTrue(assertThrows(IllegalArgumentException::class.java) { decode(malformedGuard) }
            .message.orEmpty().contains("/preconditions/1/unexpected"))
    }

    @Test
    fun `action parameters are strict even when a target still needs binding`() {
        val flow = decode(readFixture("v2-ui-tap-needs-binding.flow"))
        val action = flow.actions.single()
        val setChecked = action.copy(type = "UI_SET_CHECKED")
        val errors = validateFlowExecution(flow.copy(actions = listOf(setChecked)))
        assertTrue(errors.single().message.contains(".config/checked: required field"))

        val literal = setChecked.copy(config = JsonObject(mapOf("checked" to JsonPrimitive(true))))
        assertTrue(validateFlowExecution(flow.copy(actions = listOf(literal))).isEmpty())
    }

    @Test
    fun `transform requires an exact decimal output and distinct separators`() {
        val flow = decode(fixture).copy(variables = listOf(VariableJson("price", "INTEGER", JsonPrimitive(0))))
        val transform = flow.actions.single().copy(
            type = "TEXT_TRANSFORM",
            config = Json.parseToJsonElement(
                """{"input":"NT$ 1,299","operation":"PARSE_NUMBER","decimal_separator":".","grouping_separator":".","output_variable":"price"}""",
            ).jsonObject,
        )
        val fields = validateFlowExecution(flow.copy(actions = listOf(transform))).map { it.field }
        assertEquals(listOf("actions[0].config.grouping_separator", "actions[0].config.output_variable"), fields)
    }

    @Test
    fun `v1 rejects v2 policy or root fields instead of ignoring them`() {
        val flow = decode(fixture).copy(schemaVersion = 1)
        val rootOnly = flow.copy(actions = emptyList())
        assertTrue(FlowSerializer.decode(FlowSerializer.encode(rootOnly)).exceptionOrNull()?.message.orEmpty().startsWith("/requirements"))
        val policyOnly = flow.copy(requirements = null, execution = null, assets = null)
        assertTrue(FlowSerializer.decode(FlowSerializer.encode(policyOnly)).exceptionOrNull()?.message.orEmpty().startsWith("/actions/0/policy"))
    }

    @Test
    fun `a legacy action carrying a policy is rejected at import`() {
        val flow = decode(fixture)
        val openUrl = flow.actions.single().copy(
            type = "OPEN_URL",
            config = JsonObject(mapOf("url" to JsonPrimitive("https://example.com"))),
            origin = null,
        )
        assertTrue("actions[0].policy" in validateFlowExecution(flow.copy(actions = listOf(openUrl))).map { it.field })
        assertTrue(validateFlowExecution(flow.copy(actions = listOf(openUrl.copy(policy = null)))).none { it.field == "actions[0].policy" })
    }

    @Test
    fun `literal and variable numbers retain their JSON types in v2`() {
        val flow = decode(fixture)
        val wrong = flow.copy(
            actions = listOf(flow.actions.single().copy(
                type = "DELAY",
                policy = null,
                config = JsonObject(mapOf("duration_value" to JsonPrimitive("12"), "duration_unit" to JsonPrimitive("MS"))),
            )),
            variables = listOf(VariableJson("price", "DECIMAL", JsonPrimitive("9007199254740993.01"))),
        )
        val fields = FlowSchemaValidator.validateContract(wrong).map { it.field }
        assertTrue("actions[0].config.duration_value" in fields)
        assertTrue("variables[0].default_value" in fields)
        val exact = Json.parseToJsonElement("9007199254740993.01")
        val withNumber = wrong.copy(variables = listOf(VariableJson("price", "DECIMAL", exact)))
        assertTrue(FlowSchemaValidator.validateContract(withNumber).none { it.field == "variables[0].default_value" })
    }

    @Test
    fun `export keeps the exact decimal token from a parsed flow`() {
        val exact = Json.parseToJsonElement("9007199254740993.0100")
        val flow = decode(fixture).copy(variables = listOf(VariableJson("price", "DECIMAL", exact)))
        val restored = decode(FlowSerializer.encode(flow))
        assertEquals(exact, restored.variables.single().defaultValue)
    }

    @Test
    fun `document reading stops at the first excess byte and validates UTF-8`() {
        val input = ByteArrayInputStream(ByteArray(2 * 1024 * 1024 + 500))
        assertThrows(FlowDocumentTooLarge::class.java) { FlowSerializer.readDocument(input) }
        assertEquals(499, input.available())
        val invalidUtf8 = ByteArrayInputStream(byteArrayOf(0xc3.toByte(), 0x28))
        assertThrows(InvalidFlowDocumentEncoding::class.java) { FlowSerializer.readDocument(invalidUtf8) }
        val valid = """{"label":"搜尋"}"""
        assertEquals(valid, FlowSerializer.readDocument(valid.byteInputStream()))
    }

    @Test
    fun `deeply nested config is rejected before decoding`()  {
        val deep = """{"schema_version":1,"actions":""" + "[".repeat(70) + "]".repeat(70) + "}"
        assertTrue(FlowSerializer.decode(deep).exceptionOrNull()?.message.orEmpty().contains("nesting exceeds"))
        val quoted = """{"schema_version":1,"unrecognized":"${"[".repeat(70)}"}"""
        assertTrue(FlowSerializer.decode(quoted).exceptionOrNull()?.message.orEmpty().contains("unrecognized"))
    }
}
