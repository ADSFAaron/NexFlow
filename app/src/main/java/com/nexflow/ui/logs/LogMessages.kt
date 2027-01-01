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
package com.nexflow.ui.logs

import android.content.Context
import androidx.annotation.StringRes
import com.nexflow.R
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.ui.flows.detail.config.info

/**
 * Puts a stored run-log message into words in the reader's language — see [LogText].
 *
 * Text that is not a coded message (logs written before codes existed) is shown unchanged. A code
 * this build does not know — a log written by a newer version — falls back to its code and
 * arguments rather than disappearing, so the reason is still there to read.
 */
object LogMessages {

    /** What an argument holds, when it needs more than being printed as it is. */
    internal enum class Arg {
        /** An [ActionType] name, shown as the action's label. */
        ACTION,

        /** A [ConditionType] name, shown as the condition's label. */
        COND,

        /** Where a JSON path had got to: empty means the whole response. */
        WHERE,

        /** Why a screen step stopped: a code such as `NOT_FOUND`, shown as a sentence plus the code. */
        REASON,

        /** An app's package name, shown as its label when the app is installed. */
        PACKAGE,
    }

    internal class Spec(@param:StringRes val text: Int, val args: Map<Int, Arg> = emptyMap())

    /** Every code the app writes. A test keeps this in step with the code base. */
    internal val SPECS: Map<String, Spec> = mapOf(
        "literal_only" to Spec(R.string.logmsg_literal_only),
        "set_var_no_name" to Spec(R.string.logmsg_set_var_no_name),
        "set_var_eval" to Spec(R.string.logmsg_set_var_eval),
        "set_var_too_long" to Spec(R.string.logmsg_set_var_too_long),
        "no_executor" to Spec(R.string.logmsg_no_executor, mapOf(0 to Arg.ACTION)),
        "target_needs_binding" to Spec(R.string.logmsg_target_needs_binding),
        "action_policy_unsupported" to Spec(R.string.logmsg_action_policy_unsupported, mapOf(0 to Arg.ACTION)),
        "ui_tap_unsupported" to Spec(R.string.logmsg_ui_tap_unsupported),
        "ui_tap_failed" to Spec(R.string.logmsg_ui_tap_failed, mapOf(0 to Arg.REASON)),
        "ui_read_failed" to Spec(R.string.logmsg_ui_read_failed, mapOf(0 to Arg.REASON)),
        "ui_read_timeout" to Spec(R.string.logmsg_ui_read_timeout, mapOf(0 to Arg.PACKAGE, 1 to Arg.REASON)),
        "ui_node_change_failed" to Spec(R.string.logmsg_ui_node_change_failed, mapOf(0 to Arg.REASON)),
        "ui_node_outcome_unknown" to Spec(R.string.logmsg_ui_node_outcome_unknown),
        "text_transform_failed" to Spec(R.string.logmsg_text_transform_failed),
        "output_unavailable" to Spec(R.string.logmsg_output_unavailable),
        "text_blank" to Spec(R.string.logmsg_text_blank),
        "bt_manual" to Spec(R.string.logmsg_bt_manual),
        "wifi_manual" to Spec(R.string.logmsg_wifi_manual),
        "delay_bad_value" to Spec(R.string.logmsg_delay_bad_value),
        "tts_too_long" to Spec(R.string.logmsg_tts_too_long),
        "tts_timeout" to Spec(R.string.logmsg_tts_timeout),
        "tts_interrupted" to Spec(R.string.logmsg_tts_interrupted),
        "steps_not_done" to Spec(R.string.logmsg_steps_not_done),
        "trigger_no_sensor" to Spec(R.string.logmsg_trigger_no_sensor),
        "trigger_no_location" to Spec(R.string.logmsg_trigger_no_location),
        "trigger_bad_place" to Spec(R.string.logmsg_trigger_bad_place),
        "trigger_geofence_failed" to Spec(R.string.logmsg_trigger_geofence_failed),
        "trigger_no_permission" to Spec(R.string.logmsg_trigger_no_permission),
        "trigger_failed" to Spec(R.string.logmsg_trigger_failed),
        "block_no_end" to Spec(R.string.logmsg_block_no_end),
        "block_no_start" to Spec(R.string.logmsg_block_no_start),
        "menu_stray_step" to Spec(R.string.logmsg_menu_stray_step),
        "ui_tap_outcome_unknown" to Spec(R.string.logmsg_ui_tap_outcome_unknown),
        "flow_schedule_failed" to Spec(R.string.logmsg_flow_schedule_failed),
        "action_threw" to Spec(R.string.logmsg_action_threw, mapOf(0 to Arg.ACTION)),
        "unknown_global" to Spec(R.string.logmsg_unknown_global),
        "unexpected" to Spec(R.string.logmsg_unexpected),
        "cond_failed" to Spec(R.string.logmsg_cond_failed, mapOf(0 to Arg.COND)),
        "cond_not_met" to Spec(R.string.logmsg_cond_not_met, mapOf(0 to Arg.COND)),
        "cond_unknown_type" to Spec(R.string.logmsg_cond_unknown_type),
        "cond_no_evaluator" to Spec(R.string.logmsg_cond_no_evaluator, mapOf(0 to Arg.COND)),
        "speaker_none" to Spec(R.string.logmsg_speaker_none),
        "speaker_rejected" to Spec(R.string.logmsg_speaker_rejected),
        "screenshot_capture_failed" to Spec(R.string.logmsg_screenshot_capture_failed),
        "needs_accessibility" to Spec(R.string.logmsg_needs_accessibility, mapOf(0 to Arg.ACTION)),
        "screenshot_failed" to Spec(R.string.logmsg_screenshot_failed),
        "menu_no_options" to Spec(R.string.logmsg_menu_no_options),
        "ask_no_variable" to Spec(R.string.logmsg_ask_no_variable),
        "ask_global_variable" to Spec(R.string.logmsg_ask_global_variable),
        "image_no_variable" to Spec(R.string.logmsg_image_no_variable),
        "image_no_source" to Spec(R.string.logmsg_image_no_source),
        "image_bad_value" to Spec(R.string.logmsg_image_bad_value),
        "image_unreadable" to Spec(R.string.logmsg_image_unreadable),
        "image_too_large" to Spec(R.string.logmsg_image_too_large),
        "image_save_failed" to Spec(R.string.logmsg_image_save_failed),
        "tts_init" to Spec(R.string.logmsg_tts_init),
        "tts_error" to Spec(R.string.logmsg_tts_error),
        "volume_no_level" to Spec(R.string.logmsg_volume_no_level),
        "volume_dnd" to Spec(R.string.logmsg_volume_dnd),
        "write_no_path" to Spec(R.string.logmsg_write_no_path),
        "write_dotdot" to Spec(R.string.logmsg_write_dotdot),
        "write_private" to Spec(R.string.logmsg_write_private),
        "write_mediastore" to Spec(R.string.logmsg_write_mediastore),
        "write_failed" to Spec(R.string.logmsg_write_failed),
        "wallpaper_no_image" to Spec(R.string.logmsg_wallpaper_no_image),
        "wallpaper_gone" to Spec(R.string.logmsg_wallpaper_gone),
        "wallpaper_failed" to Spec(R.string.logmsg_wallpaper_failed),
        "notif_permission" to Spec(R.string.logmsg_notif_permission),
        "notif_tap_no_app" to Spec(R.string.logmsg_notif_tap_no_app),
        "notif_tap_app_missing" to Spec(R.string.logmsg_notif_tap_app_missing),
        "notif_tap_no_url" to Spec(R.string.logmsg_notif_tap_no_url),
        "notif_tap_no_shortcut" to Spec(R.string.logmsg_notif_tap_no_shortcut),
        "notif_tap_bad_shortcut" to Spec(R.string.logmsg_notif_tap_bad_shortcut),
        "notif_tap_blocked_shortcut" to Spec(R.string.logmsg_notif_tap_blocked_shortcut),
        "share_no_text" to Spec(R.string.logmsg_share_no_text),
        "share_failed" to Spec(R.string.logmsg_share_failed),
        "dnd_access" to Spec(R.string.logmsg_dnd_access),
        "url_none" to Spec(R.string.logmsg_url_none),
        "url_open_failed" to Spec(R.string.logmsg_url_open_failed),
        "write_settings" to Spec(R.string.logmsg_write_settings),
        "brightness_no_level" to Spec(R.string.logmsg_brightness_no_level),
        "tap_coords" to Spec(R.string.logmsg_tap_coords),
        "tap_not_dispatched" to Spec(R.string.logmsg_tap_not_dispatched),
        "swipe_coords" to Spec(R.string.logmsg_swipe_coords),
        "swipe_same_point" to Spec(R.string.logmsg_swipe_same_point),
        "swipe_not_dispatched" to Spec(R.string.logmsg_swipe_not_dispatched),
        "airplane_adb" to Spec(R.string.logmsg_airplane_adb),
        "airplane_failed" to Spec(R.string.logmsg_airplane_failed),
        "app_no_package" to Spec(R.string.logmsg_app_no_package),
        "app_not_found" to Spec(R.string.logmsg_app_not_found),
        "app_launch_failed" to Spec(R.string.logmsg_app_launch_failed),
        "http_bad_method" to Spec(R.string.logmsg_http_bad_method),
        "http_global_response" to Spec(R.string.logmsg_http_global_response),
        "http_failed" to Spec(R.string.logmsg_http_failed),
        "http_too_large" to Spec(R.string.logmsg_http_too_large),
        "http_bad_header" to Spec(R.string.logmsg_http_bad_header),
        "json_invalid" to Spec(R.string.logmsg_json_invalid),
        "json_empty_segment" to Spec(R.string.logmsg_json_empty_segment),
        "json_missing_key" to Spec(R.string.logmsg_json_missing_key, mapOf(1 to Arg.WHERE)),
        "json_not_number" to Spec(R.string.logmsg_json_not_number, mapOf(1 to Arg.WHERE)),
        "json_out_of_range" to Spec(R.string.logmsg_json_out_of_range, mapOf(1 to Arg.WHERE)),
        "json_scalar" to Spec(R.string.logmsg_json_scalar, mapOf(1 to Arg.WHERE)),
        "call_no_number" to Spec(R.string.logmsg_call_no_number),
        "call_failed" to Spec(R.string.logmsg_call_failed),
        "bt_no_adapter" to Spec(R.string.logmsg_bt_no_adapter),
        "bt_permission" to Spec(R.string.logmsg_bt_permission),
        "bt_failed" to Spec(R.string.logmsg_bt_failed),
        "shortcut_none" to Spec(R.string.logmsg_shortcut_none),
        "shortcut_invalid" to Spec(R.string.logmsg_shortcut_invalid),
        "shortcut_blocked" to Spec(R.string.logmsg_shortcut_blocked),
        "shortcut_missing" to Spec(R.string.logmsg_shortcut_missing),
        "shortcut_failed" to Spec(R.string.logmsg_shortcut_failed),
        "sms_no_number" to Spec(R.string.logmsg_sms_no_number),
        "sms_no_message" to Spec(R.string.logmsg_sms_no_message),
        "sms_failed" to Spec(R.string.logmsg_sms_failed),
    )

    fun render(context: Context, stored: String?): String? {
        stored ?: return null
        val parsed = LogText.parse(stored) ?: return stored
        if (parsed.code == "screenshot_os") return context.getString(R.string.logmsg_screenshot_os)
        val spec = SPECS[parsed.code] ?: return LogText.debug(stored)
        val args = parsed.args.mapIndexed { index, value -> describe(context, spec.args[index], value) }
        // A message with fewer arguments than its wording expects (written by another version)
        // would throw while formatting; its raw form still says what happened.
        return runCatching { context.getString(spec.text, *args.toTypedArray()) }
            .getOrElse { LogText.debug(stored) }
    }

    private fun describe(context: Context, kind: Arg?, value: String): String = when (kind) {
        null -> value
        Arg.ACTION -> runCatching { ActionType.valueOf(value).info(context).label }.getOrDefault(value)
        Arg.COND -> ConditionType.fromId(value)?.info(context)?.label ?: value
        Arg.WHERE -> if (value.isEmpty()) {
            context.getString(R.string.logmsg_json_root)
        } else {
            context.getString(R.string.logmsg_json_where, value)
        }
        Arg.REASON -> REASONS[value]?.let { "${context.getString(it)} ($value)" } ?: value
        Arg.PACKAGE -> when (value) {
            "?" -> context.getString(R.string.uireason_unknown_app)
            else -> runCatching {
                val pm = context.packageManager
                "${pm.getApplicationLabel(pm.getApplicationInfo(value, 0))} ($value)"
            }.getOrDefault(value)
        }
    }

    /**
     * Why a screen step stopped, in a sentence. A code not listed here (a newer version's, or a
     * configuration problem that is not about the screen) is shown as it is.
     */
    private val REASONS: Map<String, Int> = mapOf(
        "SERVICE_DISCONNECTED" to R.string.uireason_service_disconnected,
        "UNSUPPORTED_WINDOW" to R.string.uireason_unsupported_window,
        "SCREEN_LOCKED" to R.string.uireason_screen_locked,
        "WINDOW_UNAVAILABLE" to R.string.uireason_window_unavailable,
        "WRONG_WINDOW" to R.string.uireason_wrong_window,
        "STALE_SNAPSHOT" to R.string.uireason_stale_snapshot,
        "SNAPSHOT_INCOMPLETE" to R.string.uireason_snapshot_incomplete,
        "RATE_LIMITED" to R.string.uireason_rate_limited,
        "SECURE_SCREEN" to R.string.uireason_secure_screen,
        "CAPTURE_TIMED_OUT" to R.string.uireason_capture_timed_out,
        "NOT_FOUND" to R.string.uireason_not_found,
        "AMBIGUOUS" to R.string.uireason_ambiguous,
        "TARGET_NOT_ACTIONABLE" to R.string.uireason_target_not_actionable,
        "UNSUPPORTED_ACTION" to R.string.uireason_unsupported_action,
        "SCROLL_BOUNDARY" to R.string.uireason_scroll_boundary,
        "GESTURES_BLOCKED" to R.string.uireason_gestures_blocked,
        "PRECONDITION_FAILED" to R.string.uireason_precondition_failed,
        "DISPATCH_REJECTED" to R.string.uireason_dispatch_rejected,
        "OUTCOME_UNKNOWN" to R.string.uireason_outcome_unknown,
        "TIMEOUT" to R.string.uireason_timeout,
        "POSTCONDITION_FAILED" to R.string.uireason_postcondition_failed,
        "ASSERTION_FAILED" to R.string.uireason_assertion_failed,
        "OBSERVATION_UNKNOWN" to R.string.uireason_observation_unknown,
        "SCROLL_LIMIT" to R.string.uireason_scroll_limit,
        "SCROLL_NO_PROGRESS" to R.string.uireason_scroll_no_progress,
        "NOT_MET" to R.string.uireason_not_met,
    )
}
