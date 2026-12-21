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

import android.content.Context
import androidx.core.content.edit
import com.nexflow.ai.AiServices
import com.nexflow.ai.CustomEndpoint

/**
 * The service the assistant talks to. Each keeps its own key and model, so choosing another and
 * coming back costs nothing to re-enter. The names are what is stored: never rename one.
 */
enum class AiProvider { GEMINI, OPENAI, ANTHROPIC, OPENROUTER, CUSTOM }

object AiPrefs {
    // Separate prefs file (not "nexflow_settings") so the user-supplied API key can be
    // excluded from cloud backup via data_extraction_rules.xml without dragging the rest
    // of the app settings along.
    private const val PREFS_NAME = "nexflow_ai"
    private const val KEY_API_KEY = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_PROVIDER = "ai_provider"
    private const val KEY_CUSTOM_BASE_URL = "custom_base_url"
    private const val KEY_CUSTOM_API_KEY = "custom_api_key"
    private const val KEY_CUSTOM_MODEL = "custom_model"
    private const val KEY_OPENAI_API_KEY = "openai_api_key"
    private const val KEY_OPENAI_MODEL = "openai_model"
    private const val KEY_ANTHROPIC_API_KEY = "anthropic_api_key"
    private const val KEY_ANTHROPIC_MODEL = "anthropic_model"
    private const val KEY_OPENROUTER_API_KEY = "openrouter_api_key"
    private const val KEY_OPENROUTER_MODEL = "openrouter_model"
    private const val KEY_DISCLOSED_SERVICE = "disclosed_service"
    private const val KEY_HIDE_PERSONAL = "hide_personal"

    const val DEFAULT_MODEL = "gemini-3.5-flash"

    /** The chosen service; Gemini until one is chosen, and for any value this build does not know. */
    fun getProvider(context: Context): AiProvider =
        prefs(context).getString(KEY_PROVIDER, null)
            ?.let { stored -> AiProvider.entries.firstOrNull { it.name == stored } }
            ?: AiProvider.GEMINI

    fun setProvider(context: Context, provider: AiProvider) {
        prefs(context).edit { putString(KEY_PROVIDER, provider.name) }
    }

    /** The saved custom service, or null until one has been set up. */
    fun getCustomEndpoint(context: Context): CustomEndpoint? {
        val prefs = prefs(context)
        val baseUrl = prefs.getString(KEY_CUSTOM_BASE_URL, null)?.takeIf { it.isNotBlank() } ?: return null
        val model = prefs.getString(KEY_CUSTOM_MODEL, null)?.takeIf { it.isNotBlank() } ?: return null
        val apiKey = prefs.getString(KEY_CUSTOM_API_KEY, null)?.takeIf { it.isNotBlank() }
        return CustomEndpoint(baseUrl, apiKey, model)
    }

    fun setCustomEndpoint(context: Context, endpoint: CustomEndpoint) {
        prefs(context).edit {
            putString(KEY_CUSTOM_BASE_URL, endpoint.baseUrl)
            putString(KEY_CUSTOM_API_KEY, endpoint.apiKey)
            putString(KEY_CUSTOM_MODEL, endpoint.model)
        }
    }

    /*
     * The custom service's three fields one at a time, for the AI settings page, which edits
     * each in its own dialog. A half-filled service is fine to store — getCustomEndpoint stays
     * null, and so isConfigured false, until both the address and the model are there.
     */

    fun getCustomBaseUrl(context: Context): String? =
        prefs(context).getString(KEY_CUSTOM_BASE_URL, null)?.takeIf { it.isNotBlank() }

    /** [baseUrl] must already be normalized by [CustomEndpoint.normalizeBaseUrl]. */
    fun setCustomBaseUrl(context: Context, baseUrl: String) {
        prefs(context).edit { putString(KEY_CUSTOM_BASE_URL, baseUrl) }
    }

    fun getCustomApiKey(context: Context): String? =
        prefs(context).getString(KEY_CUSTOM_API_KEY, null)?.takeIf { it.isNotBlank() }

    /** Blank clears it: the key is optional, a local server takes none. */
    fun setCustomApiKey(context: Context, key: String?) {
        prefs(context).edit {
            if (key.isNullOrBlank()) remove(KEY_CUSTOM_API_KEY) else putString(KEY_CUSTOM_API_KEY, key.trim())
        }
    }

    fun getCustomModel(context: Context): String? =
        prefs(context).getString(KEY_CUSTOM_MODEL, null)?.takeIf { it.isNotBlank() }

    fun setCustomModel(context: Context, model: String) {
        prefs(context).edit { putString(KEY_CUSTOM_MODEL, model.trim()) }
    }

    /*
     * The services with a fixed address (OpenAI, Anthropic, OpenRouter): a key and a model each. The model
     * has no default, because what a key can use is for the service to say, not for this app to
     * guess: the picker fills it in.
     */

    fun getServiceKey(context: Context, provider: AiProvider): String? = when (provider) {
        AiProvider.GEMINI -> getApiKey(context)
        AiProvider.CUSTOM -> getCustomApiKey(context)
        AiProvider.OPENAI -> prefs(context).getString(KEY_OPENAI_API_KEY, null)?.takeIf { it.isNotBlank() }
        AiProvider.ANTHROPIC -> prefs(context).getString(KEY_ANTHROPIC_API_KEY, null)?.takeIf { it.isNotBlank() }
        AiProvider.OPENROUTER -> prefs(context).getString(KEY_OPENROUTER_API_KEY, null)?.takeIf { it.isNotBlank() }
    }

    /** Blank clears it. */
    fun setServiceKey(context: Context, provider: AiProvider, key: String?) {
        when (provider) {
            AiProvider.GEMINI -> setApiKey(context, key)
            AiProvider.CUSTOM -> setCustomApiKey(context, key)
            AiProvider.OPENAI -> prefs(context).edit { putOrRemove(KEY_OPENAI_API_KEY, key) }
            AiProvider.ANTHROPIC -> prefs(context).edit { putOrRemove(KEY_ANTHROPIC_API_KEY, key) }
            AiProvider.OPENROUTER -> prefs(context).edit { putOrRemove(KEY_OPENROUTER_API_KEY, key) }
        }
    }

    /** The model chosen for [provider], or null when none has been chosen yet (Gemini always has one). */
    fun getServiceModel(context: Context, provider: AiProvider): String? = when (provider) {
        AiProvider.GEMINI -> getModel(context)
        AiProvider.CUSTOM -> getCustomModel(context)
        AiProvider.OPENAI -> prefs(context).getString(KEY_OPENAI_MODEL, null)?.takeIf { it.isNotBlank() }
        AiProvider.ANTHROPIC -> prefs(context).getString(KEY_ANTHROPIC_MODEL, null)?.takeIf { it.isNotBlank() }
        AiProvider.OPENROUTER -> prefs(context).getString(KEY_OPENROUTER_MODEL, null)?.takeIf { it.isNotBlank() }
    }

    fun setServiceModel(context: Context, provider: AiProvider, model: String) {
        when (provider) {
            AiProvider.GEMINI -> setModel(context, model)
            AiProvider.CUSTOM -> setCustomModel(context, model)
            AiProvider.OPENAI -> prefs(context).edit { putString(KEY_OPENAI_MODEL, model.trim()) }
            AiProvider.ANTHROPIC -> prefs(context).edit { putString(KEY_ANTHROPIC_MODEL, model.trim()) }
            AiProvider.OPENROUTER -> prefs(context).edit { putString(KEY_OPENROUTER_MODEL, model.trim()) }
        }
    }

    private fun android.content.SharedPreferences.Editor.putOrRemove(name: String, value: String?) {
        if (value.isNullOrBlank()) remove(name) else putString(name, value.trim())
    }

    /**
     * Where an OpenAI-style request for [provider] goes, or null when it can't be sent yet (no
     * key, no model, no address). Not for Gemini, which has its own client.
     */
    fun chatEndpoint(context: Context, provider: AiProvider): CustomEndpoint? = when (provider) {
        AiProvider.GEMINI -> null
        AiProvider.CUSTOM -> getCustomEndpoint(context)
        AiProvider.OPENAI, AiProvider.ANTHROPIC, AiProvider.OPENROUTER -> {
            val baseUrl = AiServices.of(provider).baseUrl
            val key = getServiceKey(context, provider)
            val model = getServiceModel(context, provider)
            if (baseUrl != null && key != null && model != null) CustomEndpoint(baseUrl, key, model) else null
        }
    }

    /** Whether [provider] has everything the assistant needs to run with it. */
    fun isConfigured(context: Context, provider: AiProvider): Boolean = when (provider) {
        AiProvider.GEMINI -> getApiKey(context) != null
        else -> chatEndpoint(context, provider) != null
    }

    /** Whether the assistant can run at all with the service that's selected. */
    fun isConfigured(context: Context): Boolean = isConfigured(context, getProvider(context))

    /**
     * Who the selected service is, for telling the user where their messages go and for noticing
     * when that changes: `gemini`, `openai`, `anthropic`, `openrouter`, or `custom:<host>` for an own endpoint.
     */
    fun serviceId(context: Context): String = when (val provider = getProvider(context)) {
        AiProvider.GEMINI -> "gemini"
        AiProvider.OPENAI, AiProvider.ANTHROPIC, AiProvider.OPENROUTER -> provider.name.lowercase()
        AiProvider.CUSTOM -> "custom:" + (customHost(getCustomBaseUrl(context)) ?: "")
    }

    /** The domain the selected service's messages go to; empty when a custom service has no address yet. */
    fun serviceHost(context: Context): String = when (val provider = getProvider(context)) {
        AiProvider.GEMINI -> "generativelanguage.googleapis.com"
        AiProvider.CUSTOM -> customHost(getCustomBaseUrl(context)).orEmpty()
        else -> AiServices.of(provider).host.orEmpty()
    }

    /** The domain a custom endpoint points at, or null when none is set. */
    fun customHost(baseUrl: String?): String? =
        baseUrl?.let { runCatching { java.net.URI(it).host }.getOrNull() ?: it }

    /** Whether phone numbers and contacts in a flow are hidden from the assistant. On unless turned off. */
    fun hidesPersonal(context: Context): Boolean = prefs(context).getBoolean(KEY_HIDE_PERSONAL, true)

    fun setHidesPersonal(context: Context, hide: Boolean) {
        prefs(context).edit { putBoolean(KEY_HIDE_PERSONAL, hide) }
    }

    /** Whether the user has seen the disclosure for the service that is selected now. */
    fun hasSeenDisclosure(context: Context): Boolean =
        prefs(context).getString(KEY_DISCLOSED_SERVICE, null) == serviceId(context)

    /** Remembers the disclosure was accepted for the selected service; another service asks again. */
    fun markDisclosureSeen(context: Context) {
        prefs(context).edit { putString(KEY_DISCLOSED_SERVICE, serviceId(context)) }
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getApiKey(context: Context): String? =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_API_KEY, null)
            ?.takeIf { it.isNotBlank() }

    fun setApiKey(context: Context, key: String?) {
        prefs(context).edit {
            if (key.isNullOrBlank()) remove(KEY_API_KEY) else putString(KEY_API_KEY, key.trim())
        }
    }

    fun getModel(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MODEL, null)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_MODEL

    fun setModel(context: Context, model: String) {
        prefs(context).edit { putString(KEY_MODEL, model.trim()) }
    }
}
