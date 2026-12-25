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

import android.content.Context
import android.os.Looper
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.store.SecretMask
import com.nexflow.prefs.AiPrefs
import com.nexflow.testing.decodeV1
import com.nexflow.testing.testMetadata
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/**
 * The same guarantee as [AiChatEditKeepsFieldsTest], but through the real repository: a real
 * (in-memory) Room database, the real transaction, and the real flow ↔ JSON ↔ row conversions —
 * the parts a mocked repository can't vouch for.
 */
@RunWith(AndroidJUnit4::class)
class AiChatSaveKeepsStoredFlowTest {
    private val flowId = "11111111-1111-4111-8111-111111111111"
    private lateinit var context: Context
    private lateinit var db: NexFlowDatabase
    private lateinit var repository: FlowRepositoryImpl

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
    }

    @After
    fun tearDown() = db.close()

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
            Condition("c1", "WIFI_CONNECTED", JsonObject(mapOf("ssid" to JsonPrimitive("Home"))), negate = true),
        ),
        actions = listOf(
            Action("a0", ActionType.TOAST, JsonObject(mapOf("message" to JsonPrimitive("hi"))), order = 0, enabled = true),
            Action("a1", ActionType.TOAST, JsonObject(mapOf("message" to JsonPrimitive("later"))), order = 1, enabled = false),
        ),
        variables = listOf(
            Variable("who", VariableType.STRING, "world", askOnRun = true, prompt = "Who to greet?"),
        ),
        metadata = testMetadata,
    )

    /** The model's answer to "change the first toast and keep the second one off". */
    private val proposal = decodeV1(
        """
        {"schema_version":1,"id":"$flowId","name":"New name","description":"New description",
         "tags":[],"enabled":false,"created_at":"2026-12-20T00:00:00Z","updated_at":"2026-12-20T00:00:00Z",
         "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
         "actions":[
           {"id":"b0","type":"TOAST","config":{"message":"hello"},"order":0,"enabled":true},
           {"id":"b1","type":"TOAST","config":{"message":"later"},"order":1,"enabled":false}],
         "variables":[]}
        """,
    ).getOrThrow()

    private fun saved(): Flow? = runBlocking { repository.getById(flowId) }

    /**
     * Room's work finishes on its own executor and the result comes back through the main looper,
     * so idle the looper while polling the database until [accept] likes what is stored.
     */
    private fun awaitSaved(accept: (Flow) -> Boolean): Flow? {
        repeat(100) {
            shadowOf(Looper.getMainLooper()).idle()
            saved()?.takeIf(accept)?.let { return it }
            Thread.sleep(50)
        }
        return null
    }

    @Test
    fun `an edit saved through the real repository keeps what the assistant cannot see`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        runBlocking { repository.save(stored) }
        val vm = AiChatViewModel(SavedStateHandle(), session, repository, context)

        vm.saveFlow(ChatMessage.FlowPreview(proposal))

        val flow = checkNotNull(awaitSaved { it.name == "New name" }) { "the revision was never saved" }

        assertEquals("hello", (flow.actions.first().configJson["message"] as JsonPrimitive).content)
        assertEquals(listOf(true, false), flow.actions.sortedBy { it.order }.map { it.enabled })
        assertEquals("wb_sunny", flow.icon)
        assertEquals("#FF46A758", flow.iconColor)
        assertEquals(listOf("morning", "home"), flow.tags)
        assertEquals("Someone", flow.author)
        assertEquals(stored.conditions, flow.conditions)
        assertEquals(stored.variables, flow.variables)
        assertEquals(stored.createdAt, flow.createdAt)
        assertFalse("an AI revision is always saved disabled", flow.enabled)
    }

    @Test
    fun `a first save, when nothing is stored yet, inserts the flow`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val vm = AiChatViewModel(SavedStateHandle(), session, repository, context)

        vm.saveFlow(ChatMessage.FlowPreview(proposal))

        val flow = checkNotNull(awaitSaved { true }) { "the flow was never inserted" }
        assertEquals("New name", flow.name)
    }
}
