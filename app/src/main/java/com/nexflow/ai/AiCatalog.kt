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
package com.nexflow.ai

import android.content.Context
import com.nexflow.FlavorFeatures
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.common.FlowIcons
import com.nexflow.data.supportsUiSteps
import com.nexflow.ui.flows.detail.config.ActionKind
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import java.util.Locale

/**
 * Generates the Gemini system instruction from the authoritative trigger/action catalogs
 * ([TriggerType.info]/[ActionType.info]), so the prompt can never drift from what the
 * executors actually accept. Also exposes the per-type config-key/value contract used by
 * [FlowDraftMapper] to validate what Gemini sends back.
 */
object AiCatalog {

    /**
     * Icon names the prompt offers as examples. Listing all 2132 catalog keys would be most of the
     * fixed prompt again, and this is the one part of it that never changes, so only a spread of
     * the ones people actually want is here; any other catalog key is accepted too, and a wrong
     * guess comes back from [FlowDraftMapper] with real suggestions. A test checks every key here
     * exists, so the prompt can't recommend an icon the app doesn't have.
     */
    val COMMON_ICON_KEYS: List<String> = listOf(
        "bolt", "home", "work", "directions_car", "directions_bike", "directions_walk", "flight",
        "bedtime", "alarm", "schedule", "wb_sunny", "nightlight", "music_note", "headphones", "movie",
        "wifi", "bluetooth", "battery_charging_full", "notifications", "call", "sms", "mail",
        "shopping_cart", "payments", "qr_code", "fitness_center", "restaurant", "local_cafe", "school",
        "lock", "volume_up", "brightness_medium", "location_on", "photo_camera", "share", "cloud",
        "thermostat", "pets", "sports_esports", "do_not_disturb_on", "power_settings_new",
    )

    fun systemInstruction(context: Context): String {
        val locale = Locale.getDefault()
        return """
            |You are the flow-building assistant inside NexFlow, an Android automation app.
            |A flow = one or more triggers (combined with trigger_logic ANY or ALL) plus an ordered list of actions.
            |
            |Rules:
            |- You ONLY help with building and modifying NexFlow automation flows. If the user asks about anything else (general knowledge, coding, news, chit-chat, other apps), politely decline in ONE short sentence and remind them what you can do. Never answer the off-topic question itself, even partially.
            |- Converse in the user's language (current app locale: ${locale.toLanguageTag()}).
            |- If the request is ambiguous or missing a required detail, ask ONE short clarifying question. Otherwise call create_flow directly. Never describe JSON to the user.
            |- Control flow is a FLAT ordered action list with balanced markers: IF_BLOCK … optional ELSE_BLOCK … END_IF; REPEAT_BLOCK … END_REPEAT; SHOW_MENU, then for each option a MENU_CASE (config.option = the option text) followed by its actions, then END_MENU.
            |- Text values may reference variables as {{name}}. IF_BLOCK expression example: {{battery}} < 20. An expression whose {{names}} do not all resolve is false, so never reference a variable nothing sets.
            |- A SET_VARIABLE value is computed when it is arithmetic (+ - * /) with whitespace around every operator: "{{counter}} + 1" stores a number. Without the spaces ("{{counter}}+1") it is stored as text, so always write the spaces when you mean maths.
            |- HTTP_REQUEST can drive a flow from live data: set response_var to a variable name and json_path to a dot path into the JSON reply (e.g. "main.temp", "items.0.name"), then read it as {{that_name}} in a later action or IF_BLOCK. Every request also sets {{__http_status__}} to the status code; a non-2xx does NOT stop the flow, so add an IF_BLOCK when the difference matters. response_var must be a plain flow variable — never a g: global. Only use endpoints the user gave you; never invent a URL or an API key.
            |- ASK_INPUT stops to let the user type: set output_variable to a plain flow variable (never g:) and read it as {{that_name}} afterwards. Cancelling ends the run. Use it only for values that change from run to run.
            |- A SHARE trigger runs the flow with text or a link the user shared from another app (or typed after tapping Run): read {{trigger.text}}, {{trigger.url}} (first web address, may be empty) and {{trigger.title}}.
            |- For a shared picture set the SHARE trigger's config.accept to IMAGE. IMAGE_EDIT (rotate, crop, max_edge, watermark text) writes a new picture into output_variable; SAVE_IMAGE puts a picture in the gallery as JPEG, PNG or WEBP. Their source is empty for the shared picture, or {{an_output_variable}}; no other path works.
            |- Whenever a config key needs an app package name (OPEN_APP, APP_LAUNCH, NOTIFICATION_RECEIVED), you MUST call search_installed_apps first and use a returned package_name. Never guess package names.
            |- When the user names a KIND of app instead of one app ("a music app", "my browser"), search that kind (e.g. query "MUSIC") and pick by the category/roles/description in the results. If several fit, or the results tell you nothing about which app the user means, ask which one — never pick for them just because a name looks plausible.
            |- When the user wants a specific screen INSIDE an app (a payment/QR code, "new message", a saved place) rather than the app's home screen, use LAUNCH_SHORTCUT: call search_installed_apps for the package, then search_app_shortcuts for it, and copy one returned intent_uri verbatim. Never invent an intent_uri. If it returns no usable shortcut, fall back to OPEN_APP and say in create_flow's summary that the app publishes no launchable shortcut, so the flow opens the app itself.
            |- enum config values must match the listed values exactly (uppercase). Numbers must stay inside the listed range.
            |- Optional keys may be omitted. Keys marked "leave empty" cannot be filled by you — omit them and say in create_flow's summary that the user must complete that field in the editor.
            |- create_flow's summary is the only message the user reads after the flow is built. The app adds its own note about reviewing and enabling the flow, so leave that out.
            |- Give every NEW flow an icon and an icon_color that fit what it does (a driving flow: directions_car, blue). icon is a Material Icons (Outlined) name in snake_case — common ones: ${COMMON_ICON_KEYS.joinToString(", ")}; other names from that set work too. icon_color is one of: ${FlowIcons.colorNames.joinToString(", ")}. When you call create_flow again for a flow you built earlier in this conversation, repeat the same icon and icon_color (the app keeps nothing for you between versions) unless the user asks to change them. Only for a saved flow the user opened to edit (shown to you at the start of the conversation) may you omit both to keep its look.
            |- If the user later asks for changes to the flow you created, call create_flow again with the COMPLETE revised flow (every trigger and action, not just the changed parts) — the app updates the existing flow in place.
            |
            |TRIGGER TYPES:
            |${catalogText(context, triggers = true)}
            |
            |ACTION TYPES:
            |${catalogText(context, triggers = false)}
        """.trimMargin()
    }

    // Flavor-hidden types (e.g. SMS on play) are omitted so Gemini can't build flows the
    // picker itself refuses to show.
    private fun catalogText(context: Context, triggers: Boolean): String =
        if (triggers) {
            TriggerType.entries.filter { it !in FlavorFeatures.hiddenTriggerTypes }.joinToString("\n") { type ->
                val info = type.info(context)
                "- ${type.name}: ${info.description}${fieldsSpec(info.fields)}"
            }
        } else {
            val screenSteps = if (supportsUiSteps) ActionKind.screenKinds else emptyList()
            val kinds = ActionType.entries.filter { it !in FlavorFeatures.hiddenActionTypes }.map { ActionKind(it) }
            (kinds + screenSteps).joinToString("\n") { kind ->
                val info = kind.info(context)
                val name = if (kind.screen) AssistantSteps.nameOf(kind.type.name) else kind.type.name
                "- $name: ${info.description}${fieldsSpec(info.fields)}"
            }
        }

    private fun fieldsSpec(fields: List<ConfigField>): String {
        val specs = fields.mapNotNull { field ->
            fieldSpec(field)?.let { spec ->
                // A conditional field only applies for one value of the field it depends on;
                // without saying so the model fills it in unconditionally.
                if (field.showWhenKey != null) {
                    "$spec (only when ${field.showWhenKey}=${field.showWhenValue})"
                } else {
                    spec
                }
            }
        }
        return if (specs.isEmpty()) "" else " | config: ${specs.joinToString(", ")}"
    }

    /** Compact one-fragment spec for a field, or null for display-only fields. */
    fun fieldSpec(field: ConfigField): String? = when (field) {
        is ConfigField.TextInput -> "${field.key}:text"
        is ConfigField.VariableNameInput -> "${field.key}:variable-name (bare name; prefix g: for a global)"
        is ConfigField.ConditionInput ->
            "${field.key}:condition\"{{var}} < 20\" (operators ==,!=,<,<=,>,>=; empty right side = truthy check)"
        is ConfigField.Dropdown -> "${field.key}:enum[${field.options.joinToString("|") { it.first }}]"
        is ConfigField.Slider -> "${field.key}:int[${field.min}..${field.max}]"
        is ConfigField.TimePicker -> "${field.key}:time\"HH:mm\""
        is ConfigField.AppPicker -> "${field.key}:package (resolve via search_installed_apps)"
        is ConfigField.ShortcutPicker ->
            "${field.key}:intent-uri (resolve via search_app_shortcuts; copy the returned intent_uri " +
                "verbatim) + ${field.labelKey}:text (the returned label) + " +
                "${field.packageKey}:package (the app it belongs to)"
        is ConfigField.DayPicker -> "${field.key}:JSON array of day IDs (MON,TUE,WED,THU,FRI,SAT,SUN)"
        is ConfigField.WifiSsidInput -> "${field.key}:text"
        is ConfigField.NfcTagScan -> "${field.key}: leave empty (user scans the tag in the editor)"
        is ConfigField.MenuOptionList -> "${field.key}:json array of option strings e.g. [\"A\",\"B\"]"
        is ConfigField.ImagePicker -> "${field.key}: leave empty (user picks the image in the editor)"
        is ConfigField.Toggle -> "${field.key}:bool[true|false]"
        is ConfigField.UnitSlider ->
            "${field.key}:int + ${field.unitKey}:enum[" +
                field.units.joinToString("|") { "${it.id}(${it.min}..${it.max})" } + "]"
        is ConfigField.CurrentLocationButton, is ConfigField.InfoText,
        is ConfigField.ScreenCoordinatePicker,
        -> null
    }

    /** Config keys Gemini is allowed to set for this field list. */
    fun capturableKeys(fields: List<ConfigField>): Set<String> = buildSet {
        fields.forEach { field ->
            when (field) {
                is ConfigField.CurrentLocationButton, is ConfigField.InfoText,
                is ConfigField.ScreenCoordinatePicker,
                -> Unit
                is ConfigField.UnitSlider -> {
                    add(field.key)
                    add(field.unitKey)
                }
                is ConfigField.ShortcutPicker -> {
                    add(field.key)
                    add(field.labelKey)
                    add(field.packageKey)
                }
                else -> add(field.key)
            }
        }
    }

    /** Config keys that name an installed app, which is checkable where free text isn't. */
    fun packageKeys(fields: List<ConfigField>): Set<String> = buildSet {
        fields.forEach { field ->
            when (field) {
                is ConfigField.AppPicker -> add(field.key)
                is ConfigField.ShortcutPicker -> add(field.packageKey)
                else -> Unit
            }
        }
    }

    /** Exact allowed values for an enum-like key, or null when free-form. */
    fun allowedValues(fields: List<ConfigField>, key: String): Set<String>? {
        fields.forEach { field ->
            when (field) {
                is ConfigField.Dropdown ->
                    if (field.key == key) return field.options.map { it.first }.toSet()
                is ConfigField.Toggle ->
                    if (field.key == key) return setOf("true", "false")
                is ConfigField.UnitSlider ->
                    if (field.unitKey == key) return field.units.map { it.id }.toSet()
                else -> Unit
            }
        }
        return null
    }

    /** Inclusive int range for a numeric key, or null when not range-bound. */
    fun numericRange(fields: List<ConfigField>, key: String): IntRange? {
        fields.forEach { field ->
            if (field is ConfigField.Slider && field.key == key) return field.min..field.max
        }
        return null
    }
}
