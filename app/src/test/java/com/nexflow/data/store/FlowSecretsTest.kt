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
package com.nexflow.data.store

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.FlowSerializer
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What counts as a secret in a flow the user wrote, with no store install record to say so —
 * and how a [SecretMask] built from those secrets rewrites text for each audience.
 */
class FlowSecretsTest {
    private val tokenMask = SecretMask(mapOf("token" to "sk-live-12345"))

    private fun flow(actions: List<Action> = emptyList(), variables: List<Variable> = emptyList()) = Flow(
        id = "f", schemaVersion = 1, name = "n", description = "", author = null,
        tags = emptyList(), enabled = true, createdAt = 0L, updatedAt = 0L,
        triggers = emptyList(), triggerLogic = TriggerLogic.ANY, conditions = emptyList(),
        actions = actions, variables = variables,
    )

    private fun http(vararg config: Pair<String, String>) =
        Action("a", ActionType.HTTP_REQUEST, mapOf(*config), 0, true)

    private fun hidden(flow: Flow, text: String) = FlowSecrets.derive(flow).hide(text)

    @Test
    fun `a header's value is hidden and its name is not`() {
        val f = flow(listOf(http("headers" to "Authorization: Bearer sk-live-12345\nAccept: application/json")))

        val out = hidden(f, "Authorization: Bearer sk-live-12345")

        assertTrue("sk-live-12345" !in out, out)
        assertTrue(out.startsWith("Authorization: "), out)
    }

    @Test
    fun `a key in the URL is hidden but the rest of the address is not`() {
        val f = flow(listOf(http("url" to "https://api.test/v1/items?id=42&api_key=abcd1234efgh&page=2")))

        val out = hidden(f, "https://api.test/v1/items?id=42&api_key=abcd1234efgh&page=2")

        assertTrue("abcd1234efgh" !in out, out)
        assertTrue(out.startsWith("https://api.test/v1/items?id=42&api_key="), out)
        assertTrue(out.endsWith("&page=2"), out)
    }

    @Test
    fun `a password in the address is hidden`() {
        val f = flow(listOf(http("url" to "https://admin:hunter22pw@host.test/x")))

        assertTrue("hunter22pw" !in hidden(f, "https://admin:hunter22pw@host.test/x"))
    }

    @Test
    fun `a variable named like a credential has its default hidden, another does not`() {
        val f = flow(
            variables = listOf(
                Variable("api_token", VariableType.STRING, "tok-abcdef-123456"),
                Variable("greeting", VariableType.STRING, "hello-world-1"),
            ),
        )

        assertTrue("tok-abcdef-123456" !in hidden(f, "api_token = tok-abcdef-123456"))
        assertEquals("greeting = hello-world-1", hidden(f, "greeting = hello-world-1"))
    }

    @Test
    fun `a value built from a variable is not a secret, and neither is a short one`() {
        val f = flow(
            listOf(
                http("headers" to "Authorization: Bearer {{token}}\nX-Mode: ab"),
                http("url" to "https://x.test/?key={{k}}&token=abc"),
            ),
        )

        assertTrue(FlowSecrets.derive(f).isEmpty)
    }

    @Test
    fun `the same value gets the same placeholder after the flow changes, so an old conversation still restores`() {
        val before = flow(listOf(http("headers" to "Authorization: Bearer sk-live-12345")))
        val after = flow(listOf(http("headers" to "X-A: first-1234\nAuthorization: Bearer sk-live-12345")))

        val placeholder = FlowSecrets.derive(before).hide("Bearer sk-live-12345")

        assertEquals("Bearer sk-live-12345", FlowSecrets.derive(after).restore(placeholder))
    }

    @Test
    fun `phone numbers and contacts are hidden only when asked, and coordinates never`() {
        val f = flow(
            listOf(
                Action("s", ActionType.SEND_SMS, mapOf("number" to "+886912345678", "message" to "hi"), 0, true),
                Action("c", ActionType.TOAST, mapOf("contact" to "Alice Chen", "lat" to "25.0478"), 1, true),
            ),
        )
        val text = "+886912345678 Alice Chen 25.0478"

        assertEquals(text, FlowSecrets.derive(f).hide(text))

        val hidden = FlowSecrets.derive(f, includePersonal = true).hide(text)
        assertTrue("+886912345678" !in hidden && "Alice Chen" !in hidden, hidden)
        assertTrue("25.0478" in hidden, hidden)
    }

    @Test
    fun `a store flow's secrets and the ones found in it are both hidden`() {
        val stored = SecretMask(mapOf("wifi" to "MyHomeNetwork"))
        val secrets = FlowSecrets(mockk<StoreSecrets> { coEvery { maskFor("f") } returns stored })
        val f = flow(listOf(http("headers" to "Authorization: Bearer sk-live-12345")))

        val mask = runBlocking { secrets.maskFor(f) }

        val text = "MyHomeNetwork Bearer sk-live-12345"
        val out = mask.hide(text)
        assertFalse("MyHomeNetwork" in out || "sk-live-12345" in out, out)
        assertEquals(text, mask.restore(out))
    }

    // ---- SecretMask itself ----

    @Test
    fun `each audience gets its own replacement`() {
        val text = "Authorization: Bearer sk-live-12345"
        assertEquals("Authorization: Bearer ", tokenMask.blank(text))
        assertEquals("Authorization: Bearer ••••••", tokenMask.log(text))
        assertEquals("Authorization: Bearer ⟦secret:token⟧", tokenMask.hide(text))
    }

    @Test
    fun `what the AI echoes back becomes the real value again`() {
        val shown = tokenMask.hide("Bearer sk-live-12345")
        assertEquals("Bearer sk-live-12345", tokenMask.restore(shown))
    }

    @Test
    fun `a value is found as JSON writes it too`() {
        val tricky = SecretMask(mapOf("k" to "pa\"ss\\word"))
        val encodedConfig = """{"headers":"X: pa\"ss\\word"}"""
        assertFalse("pa\\\"ss" in tricky.hide(encodedConfig))
        assertTrue("⟦secret:k⟧" in tricky.hide(encodedConfig))
    }

    @Test
    fun `a value too short to mask safely is left alone`() {
        assertEquals("a b c", SecretMask(mapOf("x" to "b")).log("a b c"))
    }

    @Test
    fun `no secrets changes nothing`() {
        assertTrue(SecretMask.NONE.isEmpty)
        assertEquals("anything", SecretMask.NONE.log("anything"))
    }

    @Test
    fun `a whole flow is cleaned in every field and comes back unchanged`() {
        val flow = FlowSerializer.decode(
            """
            {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"",
             "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
             "triggers":[],"trigger_logic":"ANY","conditions":[],
             "actions":[{"id":"a1","type":"HTTP_REQUEST","config":{"url":"https://x.test/sk-live-12345","headers":"Authorization: Bearer sk-live-12345"},"order":0,"enabled":true}],
             "variables":[],"global_variables":[]}
            """,
        ).getOrThrow()

        val blanked = tokenMask.blank(flow)
        assertFalse("sk-live-12345" in blanked.toString())
        val hidden = tokenMask.hide(flow)
        assertFalse("sk-live-12345" in hidden.toString())
        assertEquals(flow, tokenMask.restore(hidden))
    }

    @Test
    fun `stored setup is read into a mask, and broken storage means no mask`() {
        val mask = StoreSecrets.maskOf("""{"token":"sk-live-12345","wifi":"MyHome"}""", """["token"]""")
        assertEquals("a ••••••", mask.log("a sk-live-12345"))
        assertEquals("a MyHome", mask.log("a MyHome")) // not declared secret
        assertTrue(StoreSecrets.maskOf("not json", "[]").isEmpty)
    }
}
