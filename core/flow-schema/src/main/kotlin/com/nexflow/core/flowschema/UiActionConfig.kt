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
package com.nexflow.core.flowschema

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/** Typed parameters for the actions introduced by the v2 format. */
sealed interface V2ActionConfig

sealed interface TargetActionConfig : V2ActionConfig {
    val target: TargetSpec?
}

@Serializable
data class UiTapConfig(
    override val target: TargetSpec? = null,
    @SerialName("allow_clickable_ancestor") val allowClickableAncestor: Boolean = false,
    @SerialName("allow_center_tap") val allowCenterTap: Boolean = false,
    /** Screen pixels, for a step with no [target]; see [ScreenGestures]. */
    val x: String? = null,
    val y: String? = null,
    val duration: String? = null,
) : TargetActionConfig

@Serializable
data class UiLongPressConfig(
    override val target: TargetSpec? = null,
    @SerialName("duration_ms") val durationMs: Long = 600,
) : TargetActionConfig

@Serializable
data class UiSetTextConfig(val text: String, override val target: TargetSpec? = null) : TargetActionConfig

@Serializable
data class UiSetCheckedConfig(val checked: Boolean, override val target: TargetSpec? = null) : TargetActionConfig

@Serializable
data class UiQueryConfig(
    val property: QueryProperty,
    val source: QuerySource,
    @SerialName("output_variable") val outputVariable: String,
    @SerialName("status_variable") val statusVariable: String? = null,
    override val target: TargetSpec? = null,
) : TargetActionConfig

@Serializable
enum class QuerySource { NODE, OCR }

@Serializable
enum class QueryProperty {
    @SerialName("exists") EXISTS,
    @SerialName("text") TEXT,
    @SerialName("checked") CHECKED,
    @SerialName("enabled") ENABLED,
    @SerialName("selected") SELECTED,
}

@Serializable
data class UiWaitConfig(@SerialName("expected_result") val expectedResult: Boolean = true) : V2ActionConfig

@Serializable
data object UiAssertConfig : V2ActionConfig

@Serializable
data class UiScrollToConfig(
    val direction: ScrollDirection,
    override val target: TargetSpec? = null,
    val container: TargetSpec? = null,
    @SerialName("max_scrolls") val maxScrolls: Int = 10,
    @SerialName("allow_gesture_fallback") val allowGestureFallback: Boolean = false,
) : TargetActionConfig

@Serializable
enum class ScrollDirection { UP, DOWN, LEFT, RIGHT }

@Serializable
data class UiGestureConfig(
    val gesture: GestureSpec? = null,
    /** A straight swipe in screen pixels, for a step with no [gesture]; see [ScreenGestures]. */
    val x1: String? = null,
    val y1: String? = null,
    val x2: String? = null,
    val y2: String? = null,
    val duration: String? = null,
) : V2ActionConfig

@Serializable
data class UiGlobalActionConfig(val action: GlobalAction) : V2ActionConfig

@Serializable
enum class GlobalAction { BACK, HOME, RECENTS, DISMISS_NOTIFICATION_SHADE, IME_ENTER }

@Serializable
data class UiWaitForUserConfig(val message: String) : V2ActionConfig

@Serializable
data class TextTransformConfig(
    val input: String,
    val operation: TextOperation,
    @SerialName("output_variable") val outputVariable: String,
    val find: String? = null,
    val replacement: String? = null,
    @SerialName("decimal_separator") val decimalSeparator: String? = null,
    @SerialName("grouping_separator") val groupingSeparator: String? = null,
    val prefix: String? = null,
    val suffix: String? = null,
) : V2ActionConfig

@Serializable
enum class TextOperation { TRIM, REPLACE_LITERAL, PARSE_NUMBER }

object V2Actions {
    private val configurations: Map<String, KSerializer<out V2ActionConfig>> = mapOf(
        "UI_TAP" to UiTapConfig.serializer(),
        "UI_LONG_PRESS" to UiLongPressConfig.serializer(),
        "UI_SET_TEXT" to UiSetTextConfig.serializer(),
        "UI_SET_CHECKED" to UiSetCheckedConfig.serializer(),
        "UI_QUERY" to UiQueryConfig.serializer(),
        "UI_WAIT" to UiWaitConfig.serializer(),
        "UI_ASSERT" to UiAssertConfig.serializer(),
        "UI_SCROLL_TO" to UiScrollToConfig.serializer(),
        "UI_GESTURE" to UiGestureConfig.serializer(),
        "UI_GLOBAL_ACTION" to UiGlobalActionConfig.serializer(),
        "UI_WAIT_FOR_USER" to UiWaitForUserConfig.serializer(),
        "TEXT_TRANSFORM" to TextTransformConfig.serializer(),
    )

    internal fun configDescriptors(): Map<String, SerialDescriptor> =
        configurations.mapValues { it.value.descriptor }

    fun contains(type: String): Boolean = type in configurations

    /** The same strict decoding applies to stored, generated and edited actions. */
    fun decode(type: String, config: JsonObject, path: String): V2ActionConfig {
        val serializer = requireNotNull(configurations[type]) { "$path: unknown v2 action $type" }
        requireFlowJsonTypes(config, serializer.descriptor, path)
        return Json.decodeFromJsonElement(serializer, config)
    }
}
