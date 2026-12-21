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
package com.nexflow.prefs

import androidx.core.content.edit
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.ai.CustomEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Which service the assistant uses, what each keeps, and what has to be there for it to run. */
@RunWith(AndroidJUnit4::class)
class AiPrefsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun rawPrefs() = context.getSharedPreferences("nexflow_ai", android.content.Context.MODE_PRIVATE)

    @Test
    fun `an install that never chose a service uses Gemini, and an unknown value falls back to it`() {
        assertEquals(AiProvider.GEMINI, AiPrefs.getProvider(context))

        rawPrefs().edit { putString("ai_provider", "SOME_FUTURE_SERVICE") }
        assertEquals(AiProvider.GEMINI, AiPrefs.getProvider(context))
    }

    @Test
    fun `what the earlier versions stored is still read`() {
        // Written by builds that only knew Gemini and the custom service.
        rawPrefs().edit {
            putString("ai_provider", "CUSTOM")
            putString("gemini_api_key", "AIza-old")
            putString("gemini_model", "gemini-old")
            putString("custom_base_url", "https://llm.example.com/v1")
            putString("custom_model", "qwen3")
        }

        assertEquals(AiProvider.CUSTOM, AiPrefs.getProvider(context))
        assertEquals("AIza-old", AiPrefs.getServiceKey(context, AiProvider.GEMINI))
        assertEquals("gemini-old", AiPrefs.getServiceModel(context, AiProvider.GEMINI))
        assertEquals(
            CustomEndpoint("https://llm.example.com/v1", null, "qwen3"),
            AiPrefs.chatEndpoint(context, AiProvider.CUSTOM),
        )
    }

    @Test
    fun `each service keeps its own key and model`() {
        AiPrefs.setServiceKey(context, AiProvider.GEMINI, "AIza-1")
        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "sk-openai")
        AiPrefs.setServiceKey(context, AiProvider.OPENROUTER, "sk-or")
        AiPrefs.setServiceModel(context, AiProvider.OPENAI, "gpt-a")
        AiPrefs.setServiceModel(context, AiProvider.OPENROUTER, "vendor/b")

        assertEquals("AIza-1", AiPrefs.getServiceKey(context, AiProvider.GEMINI))
        assertEquals("sk-openai", AiPrefs.getServiceKey(context, AiProvider.OPENAI))
        assertEquals("sk-or", AiPrefs.getServiceKey(context, AiProvider.OPENROUTER))
        assertEquals("gpt-a", AiPrefs.getServiceModel(context, AiProvider.OPENAI))
        assertEquals("vendor/b", AiPrefs.getServiceModel(context, AiProvider.OPENROUTER))

        // Changing one leaves the others alone.
        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "sk-openai-2")
        assertEquals("sk-or", AiPrefs.getServiceKey(context, AiProvider.OPENROUTER))
        assertEquals("AIza-1", AiPrefs.getServiceKey(context, AiProvider.GEMINI))
    }

    @Test
    fun `a blank key clears it, and a key is stored without its surrounding spaces`() {
        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "  sk-openai \n")
        assertEquals("sk-openai", AiPrefs.getServiceKey(context, AiProvider.OPENAI))

        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "  ")
        assertNull(AiPrefs.getServiceKey(context, AiProvider.OPENAI))
    }

    @Test
    fun `OpenAI and OpenRouter need a key and a model, and nothing is guessed for the model`() {
        assertNull(AiPrefs.getServiceModel(context, AiProvider.OPENAI))

        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "sk-openai")
        assertFalse(AiPrefs.isConfigured(context, AiProvider.OPENAI))
        assertNull(AiPrefs.chatEndpoint(context, AiProvider.OPENAI))

        AiPrefs.setServiceModel(context, AiProvider.OPENAI, "gpt-a")
        assertTrue(AiPrefs.isConfigured(context, AiProvider.OPENAI))
        assertEquals(
            CustomEndpoint("https://api.openai.com/v1", "sk-openai", "gpt-a"),
            AiPrefs.chatEndpoint(context, AiProvider.OPENAI),
        )

        AiPrefs.setServiceKey(context, AiProvider.OPENROUTER, "sk-or")
        AiPrefs.setServiceModel(context, AiProvider.OPENROUTER, "vendor/b")
        assertEquals(
            CustomEndpoint("https://openrouter.ai/api/v1", "sk-or", "vendor/b"),
            AiPrefs.chatEndpoint(context, AiProvider.OPENROUTER),
        )
    }

    @Test
    fun `Claude keeps its own key and model, and is only usable with both`() {
        AiPrefs.setServiceKey(context, AiProvider.OPENAI, "sk-openai")
        AiPrefs.setServiceModel(context, AiProvider.OPENAI, "gpt-a")
        assertNull(AiPrefs.getServiceKey(context, AiProvider.ANTHROPIC))

        AiPrefs.setServiceKey(context, AiProvider.ANTHROPIC, "sk-ant")
        assertFalse(AiPrefs.isConfigured(context, AiProvider.ANTHROPIC))
        assertNull(AiPrefs.getServiceModel(context, AiProvider.ANTHROPIC))

        AiPrefs.setServiceModel(context, AiProvider.ANTHROPIC, " claude-a ")
        assertTrue(AiPrefs.isConfigured(context, AiProvider.ANTHROPIC))
        assertEquals(
            CustomEndpoint("https://api.anthropic.com/v1", "sk-ant", "claude-a"),
            AiPrefs.chatEndpoint(context, AiProvider.ANTHROPIC),
        )
        assertEquals("the others are untouched", "sk-openai", AiPrefs.getServiceKey(context, AiProvider.OPENAI))
        assertEquals("gpt-a", AiPrefs.getServiceModel(context, AiProvider.OPENAI))
    }

    @Test
    fun `whether the assistant can run follows the chosen service`() {
        AiPrefs.setServiceKey(context, AiProvider.GEMINI, "AIza-1")
        assertTrue(AiPrefs.isConfigured(context))

        AiPrefs.setProvider(context, AiProvider.OPENAI)
        assertFalse("Gemini being set up does not make OpenAI usable", AiPrefs.isConfigured(context))
    }

    @Test
    fun `every service is its own party to the disclosure`() {
        fun id(provider: AiProvider): String {
            AiPrefs.setProvider(context, provider)
            return AiPrefs.serviceId(context)
        }
        AiPrefs.setCustomBaseUrl(context, "https://llm.example.com/v1")

        assertEquals("gemini", id(AiProvider.GEMINI))
        assertEquals("openai", id(AiProvider.OPENAI))
        assertEquals("anthropic", id(AiProvider.ANTHROPIC))
        assertEquals("openrouter", id(AiProvider.OPENROUTER))
        assertEquals("custom:llm.example.com", id(AiProvider.CUSTOM))
    }

    @Test
    fun `the disclosure names the host messages really go to`() {
        AiPrefs.setProvider(context, AiProvider.OPENAI)
        assertEquals("api.openai.com", AiPrefs.serviceHost(context))
        AiPrefs.setProvider(context, AiProvider.ANTHROPIC)
        assertEquals("api.anthropic.com", AiPrefs.serviceHost(context))
        AiPrefs.setProvider(context, AiProvider.OPENROUTER)
        assertEquals("openrouter.ai", AiPrefs.serviceHost(context))
        AiPrefs.setProvider(context, AiProvider.CUSTOM)
        assertEquals("", AiPrefs.serviceHost(context))
    }
}
