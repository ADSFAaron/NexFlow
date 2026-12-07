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
package com.nexflow.ui.ai

import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.data.store.SecretMask
import com.nexflow.prefs.AiPrefs
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The chat shows `⟦secret:…⟧`; keeping the AI's revision must save the real value, not the placeholder. */
@RunWith(AndroidJUnit4::class)
class AiChatSaveSecretsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val token = "sk-live-12345"
    private val mask = SecretMask(mapOf("auto_1" to "Bearer $token"))

    private val session = mockk<AiChatSession>(relaxed = true).also {
        every { it.messages } returns MutableStateFlow(emptyList())
        every { it.isThinking } returns MutableStateFlow(false)
        every { it.thinkingStep } returns MutableStateFlow(null)
        every { it.streamingText } returns MutableStateFlow(null)
        every { it.editingFlow } returns MutableStateFlow(null)
        every { it.baselineFlow } returns MutableStateFlow(null)
        every { it.draft } returns MutableStateFlow("")
        every { it.pendingImages } returns MutableStateFlow(emptyList())
        every { it.conversationId } returns MutableStateFlow(0)
        every { it.savedFlowId } returns "11111111-1111-4111-8111-111111111111"
        every { it.secretMask } returns mask
    }

    @Test
    fun `saving the model's revision puts the real token back`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val repository = mockk<FlowRepository>(relaxed = true)
        val vm = AiChatViewModel(SavedStateHandle(), session, repository, context)
        val flow = FlowSerializer.decode(
            """
            {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"",
             "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
             "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
             "actions":[{"id":"a1","type":"HTTP_REQUEST","config":{"url":"https://x.test/","method":"GET","headers":"Authorization: ${mask.hide("Bearer $token")}"},"order":0,"enabled":true}],
             "variables":[]}
            """,
        ).getOrThrow()

        vm.saveFlow(ChatMessage.FlowPreview(flow))

        val saved = slot<Flow>()
        coVerify(timeout = 5_000) { repository.save(capture(saved)) }
        val headers = saved.captured.actions.single().configJson["headers"].toString()
        assertTrue("the real token was not put back: $headers", token in headers)
        assertEquals(false, "⟦secret" in headers)
    }
}
