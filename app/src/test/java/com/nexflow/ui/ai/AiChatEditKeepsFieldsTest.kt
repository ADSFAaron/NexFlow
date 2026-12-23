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
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.data.store.SecretMask
import com.nexflow.prefs.AiPrefs
import com.nexflow.testing.decodeV1
import com.nexflow.testing.testMetadata
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * An edit proposed by the assistant describes only what it can see and set: name, description,
 * triggers and actions. Keeping it must not wipe the rest of the flow the user set up by hand.
 */
@RunWith(AndroidJUnit4::class)
class AiChatEditKeepsFieldsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val flowId = "11111111-1111-4111-8111-111111111111"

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
        every { it.savedFlowId } returns flowId
        every { it.secretMask } returns SecretMask.NONE
    }

    /** A flow the user has been working on by hand: icon, colour, tags, a guard, a variable, a switched-off step. */
    private val stored = Flow(
        id = flowId,
        schemaVersion = 2,
        name = "Old name",
        description = "Old description",
        author = "Someone",
        icon = "wb_sunny",
        iconColor = "#FF46A758",
        tags = listOf("morning", "home"),
        enabled = true,
        createdAt = 1_700_000_000_000L,
        updatedAt = 1_700_000_100_000L,
        triggers = listOf(Trigger("t0", TriggerType.MANUAL, JsonObject(emptyMap()))),
        triggerLogic = TriggerLogic.ANY,
        conditions = listOf(
            Condition("c1", "WIFI_CONNECTED", JsonObject(mapOf("ssid" to JsonPrimitive("Home"))), negate = false),
        ),
        actions = listOf(
            Action("a0", ActionType.TOAST, JsonObject(mapOf("message" to JsonPrimitive("hi"))), order = 0, enabled = false),
        ),
        variables = listOf(
            Variable("who", VariableType.STRING, "world", askOnRun = true, prompt = "Who to greet?"),
        ),
        metadata = testMetadata,
    )

    /** What the model sends back after "change the toast text": a draft that knows nothing of the above. */
    private val proposal = decodeV1(
        """
        {"schema_version":1,"id":"$flowId","name":"New name","description":"New description",
         "tags":[],"enabled":false,"created_at":"2026-12-20T00:00:00Z","updated_at":"2026-12-20T00:00:00Z",
         "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
         "actions":[{"id":"a1","type":"TOAST","config":{"message":"hello"},"order":0,"enabled":true}],
         "variables":[]}
        """,
    ).getOrThrow()

    private fun saveProposal(): Flow {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val repository = mockk<FlowRepository>(relaxed = true)
        var saved: Flow? = null
        // Run the transform against the stored flow, as the real repository does in a transaction.
        coEvery { repository.updateExisting(flowId, any()) } coAnswers {
            val transform = secondArg<(Flow) -> Flow>()
            saved = transform(stored)
            true
        }
        val vm = AiChatViewModel(SavedStateHandle(), session, repository, context)

        vm.saveFlow(ChatMessage.FlowPreview(proposal))

        coVerify(timeout = 5_000) { repository.updateExisting(flowId, any()) }
        return assertNotNull("the revision was not saved onto the stored flow", saved).let { saved!! }
    }

    @Test
    fun `the revision's own fields are applied`() {
        val result = saveProposal()
        assertEquals("New name", result.name)
        assertEquals("New description", result.description)
        assertEquals("hello", (result.actions.single().configJson["message"] as JsonPrimitive).content)
    }

    @Test
    fun `icon, colour, tags and author survive an edit`() {
        val result = saveProposal()
        assertEquals("wb_sunny", result.icon)
        assertEquals("#FF46A758", result.iconColor)
        assertEquals(listOf("morning", "home"), result.tags)
        assertEquals("Someone", result.author)
    }

    @Test
    fun `flow-level conditions and declared variables survive an edit`() {
        val result = saveProposal()
        assertEquals(stored.conditions, result.conditions)
        assertEquals(stored.variables, result.variables)
        assertEquals(true, result.variables.single().askOnRun)
    }

    @Test
    fun `an edit keeps when the flow was created and still saves it switched off`() {
        val result = saveProposal()
        assertEquals(stored.createdAt, result.createdAt)
        assertFalse("an AI revision is always saved disabled", result.enabled)
    }
}
