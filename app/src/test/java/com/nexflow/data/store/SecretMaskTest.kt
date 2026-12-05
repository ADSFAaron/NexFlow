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

import com.nexflow.core.flowschema.FlowSerializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SecretMaskTest {
    private val mask = SecretMask(mapOf("token" to "sk-live-12345"))

    @Test
    fun `each audience gets its own replacement`() {
        val text = "Authorization: Bearer sk-live-12345"
        assertEquals("Authorization: Bearer ", mask.blank(text))
        assertEquals("Authorization: Bearer ••••••", mask.log(text))
        assertEquals("Authorization: Bearer ⟦secret:token⟧", mask.hide(text))
    }

    @Test
    fun `what the AI echoes back becomes the real value again`() {
        val shown = mask.hide("Bearer sk-live-12345")
        assertEquals("Bearer sk-live-12345", mask.restore(shown))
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

        val blanked = mask.blank(flow)
        assertFalse("sk-live-12345" in blanked.toString())
        val hidden = mask.hide(flow)
        assertFalse("sk-live-12345" in hidden.toString())
        assertEquals(flow, mask.restore(hidden))
    }

    @Test
    fun `stored setup is read into a mask, and broken storage means no mask`() {
        val mask = StoreSecrets.maskOf("""{"token":"sk-live-12345","wifi":"MyHome"}""", """["token"]""")
        assertEquals("a ••••••", mask.log("a sk-live-12345"))
        assertEquals("a MyHome", mask.log("a MyHome")) // not declared secret
        assertTrue(StoreSecrets.maskOf("not json", "[]").isEmpty)
    }
}
