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

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.prefs.AiPrefs
import com.nexflow.prefs.AiProvider
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The notice before the first message goes to a service: shown once, again when the service
 * changes, and a declined one leaves the message unsent. It is an AlertDialog, so Robolectric
 * and not a screenshot.
 */
@RunWith(AndroidJUnit4::class)
class AiDisclosureTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val session = mockk<AiChatSession>(relaxed = true).also {
        io.mockk.every { it.messages } returns MutableStateFlow(emptyList())
        io.mockk.every { it.isThinking } returns MutableStateFlow(false)
        io.mockk.every { it.thinkingStep } returns MutableStateFlow(null)
        io.mockk.every { it.streamingText } returns MutableStateFlow(null)
        io.mockk.every { it.editingFlow } returns MutableStateFlow(null)
        io.mockk.every { it.baselineFlow } returns MutableStateFlow(null)
        io.mockk.every { it.draft } returns MutableStateFlow("")
        io.mockk.every { it.pendingImages } returns MutableStateFlow(emptyList())
        io.mockk.every { it.conversationId } returns MutableStateFlow(0)
    }

    private fun viewModel() = AiChatViewModel(SavedStateHandle(), session, mockk<FlowRepository>(relaxed = true), context)

    @Test
    fun `the first message waits for the user to agree, and then goes`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val vm = viewModel()

        vm.sendMessage("hello")

        assertEquals(AiDisclosure.Gemini, vm.disclosure.value)
        verify(exactly = 0) { session.send(any()) }

        vm.acceptDisclosure()

        assertNull(vm.disclosure.value)
        verify(exactly = 1) { session.send("hello") }
    }

    @Test
    fun `once agreed it does not ask again`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val vm = viewModel()
        vm.sendMessage("one")
        vm.acceptDisclosure()

        vm.sendMessage("two")

        assertNull(vm.disclosure.value)
        verify { session.send("two") }
    }

    @Test
    fun `declining sends nothing and the next message asks again`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val vm = viewModel()
        vm.sendMessage("hello")

        vm.declineDisclosure()

        assertNull(vm.disclosure.value)
        verify(exactly = 0) { session.send(any()) }
        vm.sendMessage("hello")
        assertEquals(AiDisclosure.Gemini, vm.disclosure.value)
    }

    @Test
    fun `another service or another address is asked about again`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val vm = viewModel()
        vm.sendMessage("a")
        vm.acceptDisclosure()

        AiPrefs.setProvider(context, AiProvider.CUSTOM)
        AiPrefs.setCustomBaseUrl(context, "https://llm.example.com/v1")
        vm.sendMessage("b")
        assertEquals(AiDisclosure.Custom("llm.example.com"), vm.disclosure.value)
        vm.acceptDisclosure()

        AiPrefs.setCustomBaseUrl(context, "https://other.example.org/v1")
        vm.sendMessage("c")
        assertEquals(AiDisclosure.Custom("other.example.org"), vm.disclosure.value)
    }

    @Test
    fun `OpenAI names its host, OpenRouter gets its own notice because it passes the request on`() {
        AiPrefs.setApiKey(context, "AIza-test-key")
        val vm = viewModel()
        vm.sendMessage("a")
        vm.acceptDisclosure()

        AiPrefs.setProvider(context, AiProvider.OPENAI)
        vm.sendMessage("b")
        assertEquals(AiDisclosure.Custom("api.openai.com"), vm.disclosure.value)
        vm.acceptDisclosure()

        AiPrefs.setProvider(context, AiProvider.OPENROUTER)
        vm.sendMessage("c")
        assertEquals(AiDisclosure.OpenRouter, vm.disclosure.value)
    }

    private fun assertThreeGroups() {
        // The same three groups for every service: what is sent, what is hidden, what goes as it is.
        listOf(
            R.string.ai_disclosure_group_sent,
            R.string.ai_disclosure_item_messages,
            R.string.ai_disclosure_item_flow,
            R.string.ai_disclosure_group_hidden,
            R.string.ai_disclosure_item_secrets,
            R.string.ai_disclosure_item_personal,
            R.string.ai_disclosure_group_asis,
            R.string.ai_disclosure_item_rest,
        ).forEach { rule.onNodeWithText(context.getString(it)).assertExists() }
    }

    @Test
    fun `the OpenRouter notice says it hands the messages to the model's provider`() {
        rule.setContent {
            AiDisclosureDialog(AiDisclosure.OpenRouter, onAccept = {}, onDecline = {})
        }

        rule.onNodeWithText(context.getString(R.string.ai_disclosure_to_openrouter)).assertExists()
        assertThreeGroups()
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_group_note)).assertExists()
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_note_openrouter)).assertExists()
    }

    @Test
    fun `the Gemini notice warns about the free tier and the age limit`() {
        rule.setContent {
            AiDisclosureDialog(AiDisclosure.Gemini, onAccept = {}, onDecline = {})
        }

        rule.onNodeWithText(context.getString(R.string.ai_disclosure_to_gemini)).assertExists()
        assertThreeGroups()
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_note_gemini_free)).assertExists()
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_note_gemini_age)).assertExists()
    }

    @Test
    fun `the dialog names the service and answers through its buttons`() {
        var accepted = false
        rule.setContent {
            AiDisclosureDialog(AiDisclosure.Custom("llm.example.com"), onAccept = { accepted = true }, onDecline = {})
        }

        rule.onNodeWithText(context.getString(R.string.ai_disclosure_title)).assertExists()
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_to_other, "llm.example.com")).assertExists()
        assertThreeGroups()
        // Nothing extra to warn about for a service whose terms are not ours to describe.
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_group_note)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.ai_disclosure_accept)).performClick()
        assertTrue(accepted)
    }
}
