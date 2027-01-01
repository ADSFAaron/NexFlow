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
package com.nexflow.ui.flows.detail.config

import androidx.compose.material.icons.outlined.Crop
import com.nexflow.executor.SaveImageActionExecutor
import com.nexflow.executor.ImageEditActionExecutor
import android.content.Context
import android.media.AudioManager
import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.AirplanemodeActive
import androidx.compose.material.icons.outlined.AppShortcut
import androidx.compose.material.icons.outlined.Bluetooth
import androidx.compose.material.icons.outlined.Brightness6
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material.icons.outlined.CallSplit
import androidx.compose.material.icons.outlined.Chat
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.DoNotDisturb
import androidx.compose.material.icons.outlined.Done
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.MergeType
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.OpenInBrowser
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.SaveAlt
import androidx.compose.material.icons.outlined.Screenshot
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Sms
import androidx.compose.material.icons.outlined.SpeakerPhone
import androidx.compose.material.icons.outlined.Swipe
import androidx.compose.material.icons.outlined.Timer
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material.icons.outlined.VolumeUp
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.ui.graphics.vector.ImageVector
import com.nexflow.R
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.executor.AskInputActionExecutor
import com.nexflow.executor.NotificationActionExecutor
import com.nexflow.executor.OpenAppActionExecutor
import com.nexflow.executor.VolumeActionExecutor
import kotlinx.serialization.json.JsonObject
import java.util.UUID

data class ActionInfo(
    val label: String,
    val icon: ImageVector,
    val description: String,
    val fields: List<ConfigField>,
)

/** Picker groupings, in display order. */
enum class ActionCategory(@param:StringRes val labelRes: Int) {
    CONTROL_FLOW(R.string.cat_control_flow),
    CONNECTIVITY(R.string.cat_connectivity),
    DEVICE(R.string.cat_device),
    COMMUNICATION(R.string.cat_communication),
    ALERTS(R.string.cat_alerts),
    WEB(R.string.cat_web),
    APPS_MEDIA(R.string.cat_apps_media),
    FILES_DATA(R.string.cat_files_data),
}

val ActionType.category: ActionCategory
    get() = when (this) {
        ActionType.IF_BLOCK, ActionType.ELSE_BLOCK, ActionType.END_IF,
        ActionType.REPEAT_BLOCK, ActionType.END_REPEAT,
        ActionType.DELAY, ActionType.SET_VARIABLE, ActionType.TEXT_TRANSFORM,
        ActionType.SHOW_MENU, ActionType.MENU_CASE, ActionType.END_MENU, ActionType.ASK_INPUT,
        -> ActionCategory.CONTROL_FLOW

        ActionType.WIFI_TOGGLE, ActionType.BLUETOOTH_TOGGLE, ActionType.AIRPLANE_TOGGLE,
        -> ActionCategory.CONNECTIVITY

        ActionType.VOLUME_ADJUST, ActionType.BRIGHTNESS_ADJUST,
        ActionType.DND_TOGGLE, ActionType.SCREENSHOT, ActionType.SET_WALLPAPER,
        ActionType.SPEAKERPHONE, ActionType.UI_TAP,
        ActionType.UI_QUERY, ActionType.UI_WAIT, ActionType.UI_ASSERT, ActionType.UI_SET_TEXT, ActionType.UI_SET_CHECKED,
        ActionType.UI_SCROLL_TO, ActionType.UI_LONG_PRESS, ActionType.UI_GESTURE,
        ActionType.UI_GLOBAL_ACTION, ActionType.UI_WAIT_FOR_USER,
        -> ActionCategory.DEVICE

        ActionType.SEND_SMS, ActionType.CALL_PHONE,
        -> ActionCategory.COMMUNICATION

        ActionType.NOTIFICATION, ActionType.TOAST, ActionType.TTS,
        -> ActionCategory.ALERTS

        ActionType.HTTP_REQUEST, ActionType.OPEN_URL,
        -> ActionCategory.WEB

        ActionType.OPEN_APP, ActionType.LAUNCH_SHORTCUT, ActionType.MEDIA_PLAY_PAUSE, ActionType.SHARE,
        -> ActionCategory.APPS_MEDIA

        ActionType.WRITE_FILE, ActionType.CLIPBOARD_COPY, ActionType.IMAGE_EDIT, ActionType.SAVE_IMAGE,
        -> ActionCategory.FILES_DATA
    }

/**
 * What the editor offers, and what it names a step as. A UI_TAP or UI_GESTURE at raw coordinates
 * ([screen], see [ScreenGestures]) is listed apart from the one that looks for an element: it has
 * its own name, form and summary.
 */
data class ActionKind(val type: ActionType, val screen: Boolean = false) {
    /** A new step of this kind, holding what its form collected. */
    fun toAction(values: Map<String, String>, order: Int): Action = Action(
        id = UUID.randomUUID().toString(),
        type = type,
        config = if (screen) ScreenGestures.complete(type.name, values) else values,
        order = order,
        enabled = true,
    )

    companion object {
        val screenKinds = listOf(ActionKind(ActionType.UI_TAP, true), ActionKind(ActionType.UI_GESTURE, true))

        fun of(type: ActionType, config: JsonObject) = ActionKind(type, ScreenGestures.matches(type.name, config))
    }
}

val Action.kind: ActionKind get() = ActionKind.of(type, configJson)

fun ActionKind.info(context: Context): ActionInfo = when {
    !screen -> type.info(context)
    type == ActionType.UI_TAP -> screenTapInfo(context)
    else -> screenSwipeInfo(context)
}

fun ActionKind.configSummary(context: Context, config: Map<String, String>): String = when {
    !screen -> type.configSummary(context, config)
    type == ActionType.UI_TAP -> "(${config["x"] ?: "?"}, ${config["y"] ?: "?"})"
    else -> "(${config["x1"] ?: "?"}, ${config["y1"] ?: "?"}) → (${config["x2"] ?: "?"}, ${config["y2"] ?: "?"})"
}

private fun screenTapInfo(context: Context) =
    ActionInfo(
        context.getString(R.string.act_tap_label), Icons.Outlined.TouchApp, context.getString(R.string.act_tap_desc),
        listOf(
            ConfigField.ScreenCoordinatePicker(
                "_tap_picker", context.getString(R.string.cfg_pick_coordinate), xKey = "x", yKey = "y",
            ),
            ConfigField.TextInput("x", context.getString(R.string.cfg_tap_x), hint = "540"),
            ConfigField.TextInput("y", context.getString(R.string.cfg_tap_y), hint = "1200"),
            ConfigField.TextInput("duration", context.getString(R.string.cfg_tap_duration), hint = "50"),
            ConfigField.InfoText(
                "_tap_info",
                context.getString(R.string.cfg_info_requirement_label),
                context.getString(R.string.cfg_info_tap_body),
            ),
        ),
    )

private fun screenSwipeInfo(context: Context) =
    ActionInfo(
        context.getString(R.string.act_swipe_label), Icons.Outlined.Swipe,
        context.getString(R.string.act_swipe_desc),
        listOf(
            ConfigField.ScreenCoordinatePicker(
                "_swipe_picker", context.getString(R.string.cfg_pick_swipe_path),
                xKey = "x1", yKey = "y1", endXKey = "x2", endYKey = "y2",
            ),
            ConfigField.TextInput("x1", context.getString(R.string.cfg_swipe_x1), hint = "540"),
            ConfigField.TextInput("y1", context.getString(R.string.cfg_swipe_y1), hint = "1600"),
            ConfigField.TextInput("x2", context.getString(R.string.cfg_swipe_x2), hint = "540"),
            ConfigField.TextInput("y2", context.getString(R.string.cfg_swipe_y2), hint = "600"),
            ConfigField.TextInput("duration", context.getString(R.string.cfg_swipe_duration), hint = "300"),
            ConfigField.InfoText(
                "_swipe_info",
                context.getString(R.string.cfg_info_requirement_label),
                context.getString(R.string.cfg_info_swipe_body),
            ),
        ),
    )

/** On, off or flip; the executors flip when a step says nothing. */
private fun toggleField(context: Context) = ConfigField.Dropdown(
    "state", context.getString(R.string.cfg_action), listOf(
        "ON" to context.getString(R.string.opt_on),
        "OFF" to context.getString(R.string.opt_off),
        "TOGGLE" to context.getString(R.string.opt_toggle),
    ),
    default = "TOGGLE",
)

private fun wallpaperTargets(context: Context) = listOf(
    "BOTH" to context.getString(R.string.opt_wallpaper_both),
    "HOME" to context.getString(R.string.opt_wallpaper_home),
    "LOCK" to context.getString(R.string.opt_wallpaper_lock),
)

// HTTP verbs are protocol tokens, not localizable.
private val httpMethods = listOf("GET" to "GET", "POST" to "POST", "PUT" to "PUT", "DELETE" to "DELETE", "PATCH" to "PATCH")

fun ActionType.info(context: Context): ActionInfo = when (this) {
    ActionType.TOAST -> ActionInfo(
        context.getString(R.string.act_toast_label), Icons.Outlined.Chat, context.getString(R.string.act_toast_desc),
        listOf(ConfigField.TextInput("message", context.getString(R.string.cfg_message))),
    )
    ActionType.NOTIFICATION -> ActionInfo(
        context.getString(R.string.act_notification_label), Icons.Outlined.Notifications, context.getString(R.string.act_notification_desc),
        listOf(
            ConfigField.TextInput("title", context.getString(R.string.cfg_title)),
            ConfigField.TextInput("message", context.getString(R.string.cfg_message), multiline = true),
            // What tapping the notification does. Turns a reminder into the handoff to whatever
            // the user has to do next, at whatever time they get to it.
            ConfigField.Dropdown(
                "tap_action", context.getString(R.string.cfg_tap_action), listOf(
                    NotificationActionExecutor.TAP_NONE to context.getString(R.string.opt_tap_none),
                    NotificationActionExecutor.TAP_OPEN_APP to context.getString(R.string.opt_tap_open_app),
                    NotificationActionExecutor.TAP_OPEN_URL to context.getString(R.string.opt_tap_open_url),
                    NotificationActionExecutor.TAP_OPEN_SHORTCUT to context.getString(R.string.opt_tap_open_shortcut),
                ),
            ),
            ConfigField.AppPicker(
                "tap_package", context.getString(R.string.cfg_tap_app),
                showWhenKey = "tap_action", showWhenValue = NotificationActionExecutor.TAP_OPEN_APP,
            ),
            ConfigField.TextInput(
                "tap_url", context.getString(R.string.cfg_tap_url), hint = "https://",
                showWhenKey = "tap_action", showWhenValue = NotificationActionExecutor.TAP_OPEN_URL,
            ),
            ConfigField.ShortcutPicker(
                key = "tap_shortcut_uri",
                label = context.getString(R.string.cfg_tap_shortcut),
                labelKey = "tap_shortcut_label",
                packageKey = "tap_shortcut_package",
                showWhenKey = "tap_action", showWhenValue = NotificationActionExecutor.TAP_OPEN_SHORTCUT,
            ),
        ),
    )
    ActionType.DELAY -> ActionInfo(
        context.getString(R.string.act_delay_label), Icons.Outlined.Timer, context.getString(R.string.act_delay_desc),
        listOf(
            ConfigField.UnitSlider(
                key = "duration_value",
                label = context.getString(R.string.cfg_delay_duration),
                unitKey = "duration_unit",
                units = listOf(
                    ConfigField.UnitSlider.UnitDef("MS", "ms", 0, 60_000, "ms"),
                    ConfigField.UnitSlider.UnitDef("SEC", "s", 0, 3_600, "s"),
                ),
            ),
        ),
    )
    ActionType.WIFI_TOGGLE -> ActionInfo(
        context.getString(R.string.act_wifi_label), Icons.Outlined.Wifi, context.getString(R.string.act_wifi_desc),
        listOf(toggleField(context)),
    )
    ActionType.BLUETOOTH_TOGGLE -> ActionInfo(
        context.getString(R.string.act_bluetooth_label), Icons.Outlined.Bluetooth, context.getString(R.string.act_bluetooth_desc),
        listOf(toggleField(context)),
    )
    ActionType.DND_TOGGLE -> ActionInfo(
        context.getString(R.string.act_dnd_label), Icons.Outlined.DoNotDisturb, context.getString(R.string.act_dnd_desc),
        listOf(toggleField(context)),
    )
    ActionType.VOLUME_ADJUST -> ActionInfo(
        context.getString(R.string.act_volume_label), Icons.Outlined.VolumeUp, context.getString(R.string.act_volume_desc),
        listOf(
            ConfigField.Dropdown(
                "stream", context.getString(R.string.cfg_stream), listOf(
                    "RING" to context.getString(R.string.opt_ringtone),
                    "MEDIA" to context.getString(R.string.opt_media),
                    "ALARM" to context.getString(R.string.opt_alarm),
                    "NOTIFICATION" to context.getString(R.string.opt_notification),
                ),
                default = "MEDIA",
            ),
            ConfigField.Slider(
                VolumeActionExecutor.PERCENT_KEY,
                context.getString(R.string.cfg_volume_level),
                min = 0,
                max = 100,
                unit = "%",
                // Volume scales are per-device and per-stream — media has 30 steps on one phone
                // and 15 on another — so the percentage is what gets stored and this line says
                // what it works out to here, where the user can hear it.
                describe = { ctx, values ->
                    val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                    am?.let {
                        val max = it.getStreamMaxVolume(VolumeActionExecutor.streamOf(values["stream"]))
                        val percent = values[VolumeActionExecutor.PERCENT_KEY]?.toIntOrNull() ?: 0
                        // Pluralised on the device's maximum, since that is the noun "steps"
                        // has to agree with; the current step is just an argument.
                        ctx.resources.getQuantityString(
                            R.plurals.cfg_volume_device_steps,
                            max,
                            VolumeActionExecutor.stepsFor(percent, max),
                            max,
                        )
                    }
                },
                default = 50,
            ),
        ),
    )
    ActionType.OPEN_APP -> ActionInfo(
        context.getString(R.string.act_open_app_label), Icons.Outlined.TravelExplore, context.getString(R.string.act_open_app_desc),
        listOf(
            ConfigField.AppPicker("package_name", context.getString(R.string.cfg_app)),
            ConfigField.Toggle(
                OpenAppActionExecutor.KEY_FRESH_START,
                context.getString(R.string.cfg_fresh_start),
                context.getString(R.string.cfg_fresh_start_desc),
            ),
        ),
    )
    ActionType.LAUNCH_SHORTCUT -> ActionInfo(
        context.getString(R.string.act_launch_shortcut_label), Icons.Outlined.AppShortcut, context.getString(R.string.act_launch_shortcut_desc),
        listOf(
            ConfigField.ShortcutPicker(
                key = "intent_uri",
                label = context.getString(R.string.cfg_shortcut),
                labelKey = "label",
                packageKey = "package_name",
            ),
            ConfigField.InfoText(
                "_shortcut_info",
                context.getString(R.string.cfg_info_note_label),
                context.getString(R.string.cfg_info_shortcut_body),
            ),
        ),
    )
    ActionType.OPEN_URL -> ActionInfo(
        context.getString(R.string.act_open_url_label), Icons.Outlined.OpenInBrowser, context.getString(R.string.act_open_url_desc),
        listOf(ConfigField.TextInput("url", context.getString(R.string.cfg_url), hint = "https://")),
    )
    ActionType.TTS -> ActionInfo(
        context.getString(R.string.act_tts_label), Icons.Outlined.RecordVoiceOver, context.getString(R.string.act_tts_desc),
        listOf(
            ConfigField.InfoText(
                "_lang",
                context.getString(R.string.cfg_info_language_label),
                context.getString(R.string.cfg_info_language_body),
            ),
            ConfigField.TextInput("text", context.getString(R.string.cfg_text_to_speak), multiline = true),
        ),
    )
    ActionType.CLIPBOARD_COPY -> ActionInfo(
        context.getString(R.string.act_clipboard_label), Icons.Outlined.ContentCopy, context.getString(R.string.act_clipboard_desc),
        listOf(ConfigField.TextInput("text", context.getString(R.string.cfg_text_to_copy), multiline = true)),
    )
    ActionType.HTTP_REQUEST -> ActionInfo(
        context.getString(R.string.act_http_label), Icons.Outlined.Cloud, context.getString(R.string.act_http_desc),
        listOf(
            ConfigField.TextInput("url", context.getString(R.string.cfg_url), hint = "https://api.example.com/endpoint"),
            ConfigField.Dropdown("method", context.getString(R.string.cfg_method), httpMethods),
            ConfigField.TextInput(
                "headers",
                context.getString(R.string.cfg_http_headers),
                hint = "Authorization: Bearer abc123",
                multiline = true,
            ),
            ConfigField.TextInput("body", context.getString(R.string.cfg_body_optional), multiline = true),
            // Plain text, not VariableNameInput: that field validates `g:` names as globals, and a
            // global is exactly what HttpActionExecutor cannot write.
            ConfigField.TextInput("response_var", context.getString(R.string.cfg_http_response_var), hint = "weather"),
            ConfigField.TextInput("json_path", context.getString(R.string.cfg_http_json_path), hint = "main.temp"),
            ConfigField.InfoText(
                "_response",
                context.getString(R.string.cfg_http_response_info_label),
                context.getString(R.string.cfg_http_response_info_body),
            ),
        ),
    )
    ActionType.BRIGHTNESS_ADJUST -> ActionInfo(
        context.getString(R.string.act_brightness_label), Icons.Outlined.Brightness6, context.getString(R.string.act_brightness_desc),
        listOf(
            ConfigField.InfoText(
                "_perm",
                context.getString(R.string.cfg_info_permission_label),
                context.getString(R.string.cfg_info_permission_body),
                isWarning = true,
            ),
            ConfigField.Toggle("extra_dim", context.getString(R.string.cfg_extra_dim), context.getString(R.string.cfg_extra_dim_desc)),
            ConfigField.UnitSlider(
                key = "level",
                label = context.getString(R.string.cfg_brightness_level),
                unitKey = "brightness_unit",
                units = listOf(
                    ConfigField.UnitSlider.UnitDef("PCT", "%", 0, 100, "%"),
                    ConfigField.UnitSlider.UnitDef("RAW", "raw", 0, 255, ""),
                ),
                // A step with no stored unit has always been read as raw.
                defaultUnit = "RAW",
                default = 128,
                initialUnit = "PCT",
                initial = 50,
            ),
        ),
    )
    ActionType.AIRPLANE_TOGGLE -> ActionInfo(
        context.getString(R.string.act_airplane_label), Icons.Outlined.AirplanemodeActive, context.getString(R.string.act_airplane_desc),
        listOf(toggleField(context)),
    )
    ActionType.MEDIA_PLAY_PAUSE -> ActionInfo(
        context.getString(R.string.act_media_label), Icons.Outlined.PlayArrow, context.getString(R.string.act_media_desc),
        listOf(
            ConfigField.Dropdown("action", context.getString(R.string.cfg_action), listOf(
                "PLAY" to context.getString(R.string.opt_play),
                "PAUSE" to context.getString(R.string.opt_pause),
                "TOGGLE" to context.getString(R.string.opt_play_pause),
            ), default = "TOGGLE"),
        ),
    )
    ActionType.SEND_SMS -> ActionInfo(
        context.getString(R.string.act_send_sms_label), Icons.Outlined.Sms, context.getString(R.string.act_send_sms_desc),
        listOf(
            ConfigField.TextInput("number", context.getString(R.string.cfg_phone_number)),
            ConfigField.TextInput("message", context.getString(R.string.cfg_message), multiline = true),
        ),
    )
    ActionType.CALL_PHONE -> ActionInfo(
        context.getString(R.string.act_call_label), Icons.Outlined.Call, context.getString(R.string.act_call_desc),
        listOf(ConfigField.TextInput("number", context.getString(R.string.cfg_phone_number))),
    )
    ActionType.SET_VARIABLE -> ActionInfo(
        context.getString(R.string.act_set_variable_label), Icons.Outlined.Code, context.getString(R.string.act_set_variable_desc),
        listOf(
            ConfigField.VariableNameInput("variable_name", context.getString(R.string.cfg_variable_name), hint = "counter / g:global_name"),
            // The hint doubles as the only place arithmetic is discoverable; it is an example, not
            // prose, so it needs no translation.
            ConfigField.TextInput("value", context.getString(R.string.cfg_value), hint = "{{counter}} + 1"),
            ConfigField.InfoText(
                "_setvar_global_info",
                context.getString(R.string.cfg_info_note_label),
                context.getString(R.string.cfg_info_set_global_body),
            ),
        ),
    )
    ActionType.WRITE_FILE -> ActionInfo(
        context.getString(R.string.act_write_file_label), Icons.Outlined.SaveAlt, context.getString(R.string.act_write_file_desc),
        listOf(
            ConfigField.TextInput("path", context.getString(R.string.cfg_file_path), hint = "/storage/emulated/0/nexflow/output.txt"),
            ConfigField.TextInput("content", context.getString(R.string.cfg_content), multiline = true),
        ),
    )
    ActionType.SHARE -> ActionInfo(
        context.getString(R.string.act_share_label), Icons.Outlined.Share, context.getString(R.string.act_share_desc),
        listOf(ConfigField.TextInput("text", context.getString(R.string.cfg_text_to_share), multiline = true)),
    )
    ActionType.SCREENSHOT -> ActionInfo(
        context.getString(R.string.act_screenshot_label), Icons.Outlined.Screenshot, context.getString(R.string.act_screenshot_desc),
        listOf(
            ConfigField.InfoText(
                "_screen_info",
                context.getString(R.string.cfg_info_requirement_label),
                context.getString(R.string.cfg_info_screenshot_body),
                isWarning = true,
            ),
        ),
    )
    ActionType.UI_TAP -> ActionInfo(
        context.getString(R.string.act_ui_tap_label), Icons.Outlined.TouchApp,
        context.getString(R.string.act_ui_tap_desc), emptyList(),
    )
    ActionType.UI_QUERY, ActionType.UI_WAIT, ActionType.UI_ASSERT, ActionType.TEXT_TRANSFORM,
    ActionType.UI_SET_TEXT, ActionType.UI_SET_CHECKED, ActionType.UI_SCROLL_TO,
    ActionType.UI_LONG_PRESS, ActionType.UI_GESTURE, ActionType.UI_GLOBAL_ACTION, ActionType.UI_WAIT_FOR_USER -> {
        val title = context.getString(when (this) {
            ActionType.UI_QUERY -> R.string.act_ui_query_label
            ActionType.UI_WAIT -> R.string.act_ui_wait_label
            ActionType.UI_ASSERT -> R.string.act_ui_assert_label
            ActionType.UI_SET_TEXT -> R.string.act_ui_set_text_label
            ActionType.UI_SET_CHECKED -> R.string.act_ui_set_checked_label
            ActionType.UI_SCROLL_TO -> R.string.act_ui_scroll_to_label
            ActionType.UI_LONG_PRESS -> R.string.act_ui_long_press_label
            ActionType.UI_GESTURE -> R.string.act_ui_gesture_label
            ActionType.UI_GLOBAL_ACTION -> R.string.act_ui_global_action_label
            ActionType.UI_WAIT_FOR_USER -> R.string.act_ui_wait_for_user_label
            else -> R.string.act_text_transform_label
        })
        ActionInfo(title, Icons.Outlined.TouchApp, title, emptyList())
    }
    ActionType.SPEAKERPHONE -> ActionInfo(
        context.getString(R.string.act_speaker_label), Icons.Outlined.SpeakerPhone, context.getString(R.string.act_speaker_desc),
        listOf(
            ConfigField.Dropdown(
                "state", context.getString(R.string.cfg_action), listOf(
                    "ON" to context.getString(R.string.opt_on),
                    "OFF" to context.getString(R.string.opt_off),
                ),
            ),
        ),
    )
    ActionType.SET_WALLPAPER -> ActionInfo(
        context.getString(R.string.act_set_wallpaper_label), Icons.Outlined.Wallpaper, context.getString(R.string.act_set_wallpaper_desc),
        listOf(
            ConfigField.ImagePicker("image", context.getString(R.string.cfg_wallpaper_image)),
            ConfigField.Dropdown("target", context.getString(R.string.cfg_wallpaper_target), wallpaperTargets(context)),
            ConfigField.InfoText(
                "_wallpaper_info",
                context.getString(R.string.cfg_info_note_label),
                context.getString(R.string.cfg_info_wallpaper_body),
            ),
        ),
    )
    ActionType.IF_BLOCK -> ActionInfo(
        context.getString(R.string.act_if_label), Icons.Outlined.MergeType, context.getString(R.string.act_if_desc),
        listOf(
            ConfigField.InfoText(
                "_expr_help",
                context.getString(R.string.cfg_info_condition_label),
                context.getString(R.string.cfg_info_condition_body),
            ),
            ConfigField.ConditionInput("expression", context.getString(R.string.cfg_condition)),
        ),
    )
    ActionType.ELSE_BLOCK -> ActionInfo(
        context.getString(R.string.act_else_label), Icons.Outlined.CallSplit, context.getString(R.string.act_else_desc), emptyList(),
    )
    ActionType.END_IF -> ActionInfo(
        context.getString(R.string.act_end_if_label), Icons.Outlined.Done, context.getString(R.string.act_end_if_desc), emptyList(),
    )
    ActionType.REPEAT_BLOCK -> ActionInfo(
        context.getString(R.string.act_repeat_label), Icons.Outlined.Repeat, context.getString(R.string.act_repeat_desc),
        listOf(ConfigField.Slider("count", context.getString(R.string.cfg_repeat_count), 1, 100, "×")),
    )
    ActionType.END_REPEAT -> ActionInfo(
        context.getString(R.string.act_end_repeat_label), Icons.Outlined.Done, context.getString(R.string.act_end_repeat_desc), emptyList(),
    )
    ActionType.ASK_INPUT -> ActionInfo(
        context.getString(R.string.act_ask_input_label), Icons.Outlined.Keyboard, context.getString(R.string.act_ask_input_desc),
        listOf(
            ConfigField.TextInput("title", context.getString(R.string.fd_prompt_title)),
            ConfigField.TextInput("default_value", context.getString(R.string.cfg_ask_default)),
            ConfigField.Dropdown(
                "input_type", context.getString(R.string.cfg_input_type), listOf(
                    AskInputActionExecutor.INPUT_TEXT to context.getString(R.string.opt_input_text),
                    AskInputActionExecutor.INPUT_NUMBER to context.getString(R.string.opt_input_number),
                ),
            ),
            ConfigField.TextInput(AskInputActionExecutor.KEY_OUTPUT, context.getString(R.string.cfg_ask_variable), hint = "answer"),
        ),
    )
    ActionType.IMAGE_EDIT -> ActionInfo(
        context.getString(R.string.act_image_edit_label), Icons.Outlined.Crop, context.getString(R.string.act_image_edit_desc),
        listOf(
            ConfigField.TextInput(ImageEditActionExecutor.KEY_SOURCE, context.getString(R.string.cfg_image_source), hint = "{{trigger.image}}"),
            ConfigField.Dropdown(
                ImageEditActionExecutor.KEY_ROTATE, context.getString(R.string.cfg_image_rotate),
                listOf("0", "90", "180", "270").map { it to "$it°" },
            ),
            ConfigField.Dropdown(
                ImageEditActionExecutor.KEY_CROP, context.getString(R.string.cfg_image_crop),
                listOf(ImageEditActionExecutor.CROP_NONE to context.getString(R.string.opt_crop_none)) +
                    listOf("1:1", "4:3", "3:4", "16:9", "9:16").map { it to it } +
                    (ImageEditActionExecutor.CROP_CUSTOM to context.getString(R.string.opt_crop_custom)),
            ),
            ConfigField.TextInput(
                ImageEditActionExecutor.KEY_CROP_RATIO, context.getString(R.string.cfg_image_crop_ratio), hint = "2:1",
                showWhenKey = ImageEditActionExecutor.KEY_CROP, showWhenValue = ImageEditActionExecutor.CROP_CUSTOM,
            ),
            ConfigField.TextInput(ImageEditActionExecutor.KEY_MAX_EDGE, context.getString(R.string.cfg_image_max_edge), hint = "1920"),
            ConfigField.TextInput(ImageEditActionExecutor.KEY_TEXT, context.getString(R.string.cfg_image_text), multiline = true),
            ConfigField.Dropdown(
                ImageEditActionExecutor.KEY_POSITION, context.getString(R.string.cfg_image_position), listOf(
                    "BOTTOM_RIGHT" to context.getString(R.string.opt_pos_bottom_right),
                    "BOTTOM_LEFT" to context.getString(R.string.opt_pos_bottom_left),
                    "TOP_RIGHT" to context.getString(R.string.opt_pos_top_right),
                    "TOP_LEFT" to context.getString(R.string.opt_pos_top_left),
                    "CENTER" to context.getString(R.string.opt_pos_center),
                ),
            ),
            ConfigField.Slider(ImageEditActionExecutor.KEY_TEXT_SIZE, context.getString(R.string.cfg_image_text_size), 1, 20, "%"),
            ConfigField.TextInput(ImageEditActionExecutor.KEY_OUTPUT, context.getString(R.string.cfg_image_output), hint = "edited"),
        ),
    )
    ActionType.SAVE_IMAGE -> ActionInfo(
        context.getString(R.string.act_save_image_label), Icons.Outlined.SaveAlt, context.getString(R.string.act_save_image_desc),
        listOf(
            ConfigField.TextInput(ImageEditActionExecutor.KEY_SOURCE, context.getString(R.string.cfg_image_source), hint = "{{trigger.image}}"),
            ConfigField.Dropdown(
                SaveImageActionExecutor.KEY_FORMAT, context.getString(R.string.cfg_image_format), listOf(
                    SaveImageActionExecutor.FORMAT_JPEG to "JPEG",
                    SaveImageActionExecutor.FORMAT_PNG to "PNG",
                    SaveImageActionExecutor.FORMAT_WEBP to "WebP",
                ),
            ),
            ConfigField.Slider(SaveImageActionExecutor.KEY_QUALITY, context.getString(R.string.cfg_image_quality), 1, 100, "%"),
        ),
    )
    ActionType.SHOW_MENU -> ActionInfo(
        context.getString(R.string.act_show_menu_label), Icons.Outlined.List, context.getString(R.string.act_show_menu_desc),
        listOf(
            ConfigField.TextInput("title", context.getString(R.string.fd_prompt_title), hint = context.getString(R.string.fd_menu_title_placeholder)),
            ConfigField.MenuOptionList("options", context.getString(R.string.fd_menu_options)),
        ),
    )
    ActionType.MENU_CASE -> ActionInfo(
        context.getString(R.string.act_menu_case_label), Icons.Outlined.CallSplit, context.getString(R.string.act_menu_case_desc),
        listOf(ConfigField.TextInput("option", context.getString(R.string.cfg_option_label))),
    )
    ActionType.END_MENU -> ActionInfo(
        context.getString(R.string.act_end_menu_label), Icons.Outlined.Done, context.getString(R.string.act_end_menu_desc), emptyList(),
    )
}

fun ActionType.configSummary(context: Context, config: Map<String, String>): String = when (this) {
    ActionType.TOAST -> config["message"]?.take(40) ?: context.getString(R.string.sum_no_message)
    ActionType.NOTIFICATION -> {
        val base = config["title"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_notification)
        // Name the tap target: a notification that jumps somewhere is a different thing from one
        // that just says something, and the row is where the user checks which they built.
        val target = when (config["tap_action"]) {
            NotificationActionExecutor.TAP_OPEN_APP -> config["tap_package"]?.takeIf { it.isNotBlank() }
            NotificationActionExecutor.TAP_OPEN_URL -> config["tap_url"]?.takeIf { it.isNotBlank() }
            NotificationActionExecutor.TAP_OPEN_SHORTCUT ->
                config["tap_shortcut_label"]?.takeIf { it.isNotBlank() }
                    ?: config["tap_shortcut_package"]?.takeIf { it.isNotBlank() }
            else -> null
        }
        if (target != null) context.getString(R.string.sum_notification_tap, base, target) else base
    }
    ActionType.DELAY -> {
        val v = config["duration_value"] ?: "0"
        val u = when (config["duration_unit"]) { "SEC" -> "s"; else -> "ms" }
        "$v$u"
    }
    ActionType.WIFI_TOGGLE,
    ActionType.BLUETOOTH_TOGGLE,
    ActionType.DND_TOGGLE,
    ActionType.AIRPLANE_TOGGLE -> context.getString(
        when (config["state"]) {
            "ON" -> R.string.opt_on
            "OFF" -> R.string.opt_off
            "TOGGLE" -> R.string.opt_toggle
            else -> R.string.sum_toggle
        },
    )
    ActionType.VOLUME_ADJUST -> {
        val s = context.getString(
            when (config["stream"]) {
                "RING" -> R.string.opt_ringtone
                "ALARM" -> R.string.opt_alarm
                "NOTIFICATION" -> R.string.opt_notification
                else -> R.string.opt_media
            },
        )
        val percent = config[VolumeActionExecutor.PERCENT_KEY]
        context.getString(
            R.string.sum_stream_level,
            s,
            percent?.let { "$it%" } ?: context.getString(R.string.sum_not_set),
        )
    }
    ActionType.OPEN_APP -> config["package_name"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_not_set)
    ActionType.LAUNCH_SHORTCUT -> config["label"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_not_set)
    ActionType.OPEN_URL -> config["url"]?.take(40) ?: context.getString(R.string.sum_no_url)
    ActionType.TTS -> config["text"]?.take(40) ?: context.getString(R.string.sum_no_text)
    ActionType.CLIPBOARD_COPY -> config["text"]?.take(40) ?: context.getString(R.string.sum_no_text)
    ActionType.HTTP_REQUEST -> "${config["method"] ?: "GET"} ${config["url"]?.take(30) ?: context.getString(R.string.sum_no_url)}"
    ActionType.BRIGHTNESS_ADJUST -> {
        if (config["extra_dim"] == "true") context.getString(R.string.sum_extra_dim)
        else {
            val u = if (config["brightness_unit"] == "PCT") "%" else ""
            context.getString(R.string.sum_level, config["level"] ?: "?", u)
        }
    }
    ActionType.MEDIA_PLAY_PAUSE -> context.getString(
        when (config["action"]) {
            "PLAY" -> R.string.opt_play
            "PAUSE" -> R.string.opt_pause
            else -> R.string.opt_play_pause
        },
    )
    ActionType.SEND_SMS -> config["number"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_no_number)
    ActionType.CALL_PHONE -> config["number"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_no_number)
    ActionType.SET_VARIABLE -> "${config["variable_name"] ?: "?"} = ${config["value"] ?: "?"}"
    ActionType.WRITE_FILE -> config["path"]?.take(40) ?: context.getString(R.string.sum_no_path)
    ActionType.SHARE -> config["text"]?.take(40) ?: context.getString(R.string.sum_no_text)
    ActionType.SCREENSHOT -> context.getString(R.string.sum_take_screenshot)
    ActionType.UI_TAP, ActionType.UI_QUERY, ActionType.UI_WAIT, ActionType.UI_ASSERT,
    ActionType.TEXT_TRANSFORM, ActionType.UI_SET_TEXT, ActionType.UI_SET_CHECKED, ActionType.UI_SCROLL_TO,
    ActionType.UI_LONG_PRESS, ActionType.UI_GESTURE, ActionType.UI_GLOBAL_ACTION, ActionType.UI_WAIT_FOR_USER -> info(context).label
    ActionType.SPEAKERPHONE -> context.getString(
        if (config["state"]?.uppercase() == "OFF") R.string.opt_off else R.string.opt_on,
    )
    ActionType.SET_WALLPAPER -> context.getString(
        when (config["target"]) {
            "HOME" -> R.string.opt_wallpaper_home
            "LOCK" -> R.string.opt_wallpaper_lock
            else -> R.string.opt_wallpaper_both
        },
    )
    ActionType.REPEAT_BLOCK -> "${config["count"] ?: "1"}×"
    ActionType.IF_BLOCK -> config["expression"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_no_condition)
    ActionType.ELSE_BLOCK -> context.getString(R.string.sum_otherwise)
    ActionType.END_IF -> context.getString(R.string.sum_closes_if)
    ActionType.END_REPEAT -> context.getString(R.string.sum_closes_repeat)
    ActionType.ASK_INPUT -> config["title"]?.takeIf { it.isNotBlank() }
        ?: context.getString(R.string.act_ask_input_label)
    ActionType.IMAGE_EDIT -> config[ImageEditActionExecutor.KEY_OUTPUT]?.takeIf { it.isNotBlank() }?.let { "→ {{$it}}" }
        ?: context.getString(R.string.act_image_edit_label)
    ActionType.SAVE_IMAGE -> config[SaveImageActionExecutor.KEY_FORMAT]?.takeIf { it.isNotBlank() }
        ?: SaveImageActionExecutor.FORMAT_JPEG
    ActionType.SHOW_MENU -> config["title"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_choose_option)
    ActionType.MENU_CASE -> config["option"]?.takeIf { it.isNotBlank() } ?: context.getString(R.string.sum_option)
    ActionType.END_MENU -> context.getString(R.string.sum_closes_menu)
}
