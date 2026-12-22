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

import androidx.compose.runtime.mutableStateOf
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
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Switching between the services that are set up, from the chat, without a trip to Settings. */
@RunWith(AndroidJUnit4::class)
class AiServiceSwitchTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val thinking = MutableStateFlow(false)
    private val session = mockk<AiChatSession>(relaxed = true).also {
        every { it.messages } returns MutableStateFlow(emptyList())
        every { it.isThinking } returns thinking
        every { it.thinkingStep } returns MutableStateFlow(null)
        every { it.streamingText } returns MutableStateFlow(null)
        every { it.editingFlow } returns MutableStateFlow(null)
        every { it.baselineFlow } returns MutableStateFlow(null)
        every { it.draft } returns MutableStateFlow("")
        every { it.pendingImages } returns MutableStateFlow(emptyList())
        every { it.conversationId } returns MutableStateFlow(0)
    }

    private fun viewModel() = AiChatViewModel(SavedStateHandle(), session, mockk<FlowRepository>(relaxed = true), context)

    private fun setUpGeminiAndOpenAi() {
        AiPrefs.setServiceKey(context, AiProvider.GEMINI, "AIza-1")
        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "sk-openai")
        AiPrefs.setServiceModel(context, AiProvider.OPENAI, "gpt-a")
    }

    @Test
    fun `only services that are set up are offered`() {
        setUpGeminiAndOpenAi()
        // OpenRouter has a key but no model yet: it cannot run, so it is not a choice.
        AiPrefs.setServiceKey(context, AiProvider.OPENROUTER, "sk-or")

        val choices = viewModel().serviceChoices()

        assertEquals(listOf(AiProvider.GEMINI, AiProvider.OPENAI), choices.map { it.provider })
        assertEquals("gpt-a", choices.last().model)
    }

    @Test
    fun `choosing a service sends the next message there, and the header says so`() {
        setUpGeminiAndOpenAi()
        val vm = viewModel()
        assertEquals(AiProvider.GEMINI, vm.service.value.provider)

        vm.selectService(AiProvider.OPENAI)

        assertEquals(AiProvider.OPENAI, AiPrefs.getProvider(context))
        assertEquals(ServiceChoice(AiProvider.OPENAI, "gpt-a"), vm.service.value)
    }

    @Test
    fun `a service that is not set up cannot be chosen`() {
        setUpGeminiAndOpenAi()
        val vm = viewModel()

        vm.selectService(AiProvider.OPENROUTER)

        assertEquals(AiProvider.GEMINI, AiPrefs.getProvider(context))
        assertEquals(AiProvider.GEMINI, vm.service.value.provider)
    }

    @Test
    fun `nothing is switched while a reply is on its way`() {
        setUpGeminiAndOpenAi()
        val vm = viewModel()
        thinking.value = true

        vm.selectService(AiProvider.OPENAI)

        assertEquals(AiProvider.GEMINI, AiPrefs.getProvider(context))
    }

    @Test
    fun `the header chip names the service and its model, with a short name for an own address`() {
        // Found on a real phone: the long name of that service pushed its model off the chip.
        val service = mutableStateOf(ServiceChoice(AiProvider.OPENAI, "gpt-a"))
        rule.setContent { ServiceChip(service.value, enabled = true, onClick = {}) }

        // "GPT", not "OpenAI", and the id is not repeated after it; "gpt-a" has nothing left to
        // say but "A".
        rule.onNodeWithText("GPT · A").assertExists()

        service.value = ServiceChoice(AiProvider.CUSTOM, "qwen3")
        rule.onNodeWithText(context.getString(R.string.ai_service_custom_short) + " · qwen3").assertExists()
    }

    @Test
    fun `Claude's ids are written the way people say them, and a name too long for the chip is left to the sheet`() {
        assertEquals("Sonnet 5.5", shortModelName(AiProvider.ANTHROPIC, "claude-sonnet-5-5"))
        assertEquals("Opus 5", shortModelName(AiProvider.ANTHROPIC, "claude-opus-5"))
        assertEquals("Haiku 4.5", shortModelName(AiProvider.ANTHROPIC, "claude-haiku-4-5-20251001"))
        // Anything it does not recognise, and every other service's model, is shown as it is.
        assertEquals("claude-next-gen", shortModelName(AiProvider.ANTHROPIC, "claude-next-gen"))
        assertEquals("claude-sonnet-5-5", shortModelName(AiProvider.OPENAI, "claude-sonnet-5-5"))
        assertEquals("3.6 Flash", shortModelName(AiProvider.GEMINI, "gemini-3.6-flash"))
        assertEquals("6 Luna", shortModelName(AiProvider.OPENAI, "gpt-6-luna"))
        assertEquals("o4-mini", shortModelName(AiProvider.OPENAI, "o4-mini"))
        assertEquals("gpt-", shortModelName(AiProvider.OPENAI, "gpt-"))
        // Another service's model is its own id, whatever it starts with.
        assertEquals("gpt-oss", shortModelName(AiProvider.CUSTOM, "gpt-oss"))

        val service = mutableStateOf(ServiceChoice(AiProvider.ANTHROPIC, "claude-sonnet-5-5"))
        rule.setContent { ServiceChip(service.value, enabled = true, onClick = {}) }
        rule.onNodeWithText("Claude · Sonnet 5.5").assertExists()

        service.value = ServiceChoice(AiProvider.OPENAI, "a-model-name-far-too-long-for-a-header")
        rule.onNodeWithText("GPT").assertExists()
    }

    @Test
    fun `the sheet lists the services, marks the current one, and hands back the choice`() {
        val gemini = ServiceChoice(AiProvider.GEMINI, "gemini-3.5-flash")
        val openAi = ServiceChoice(AiProvider.OPENAI, "gpt-a")
        var picked: ServiceChoice? = null
        var settingsOpened = false
        rule.setContent {
            ServiceSheet(
                choices = listOf(gemini, openAi),
                current = gemini,
                onPick = { picked = it },
                onOpenSettings = { settingsOpened = true },
                onDismiss = {},
            )
        }

        rule.onNodeWithText("Gemini").assertExists()
        rule.onNodeWithText("gemini-3.5-flash").assertExists()
        rule.onNodeWithText("gpt-a").performClick()
        assertEquals(openAi, picked)

        assertFalse(settingsOpened)
        rule.onNodeWithText(context.getString(R.string.ai_service_settings)).performClick()
        assertEquals(true, settingsOpened)
    }
}
