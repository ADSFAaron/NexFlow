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

import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.core.flowschema.V2Actions
import kotlinx.serialization.json.JsonObject

/** How the steps of a flow v2 are named to the assistant. */
internal object AssistantSteps {
    /**
     * Stands for a step the assistant can neither read nor write: one that works on what is on
     * screen. It holds text read from other apps, so only the step's id travels, and the model
     * sends that back to keep the step.
     */
    const val KEPT = "KEPT_STEP"
    const val REF = "ref"

    fun isKept(type: String, config: JsonObject): Boolean =
        V2Actions.contains(type) && !ScreenGestures.matches(type, config)

    /** Coordinate steps go by their 1.x names, which the assistant's catalog describes. */
    private val screenNames = mapOf("UI_TAP" to "SIMULATE_TAP", "UI_GESTURE" to "SIMULATE_SWIPE")

    fun nameOf(type: String, config: JsonObject): String =
        screenNames[type]?.takeIf { ScreenGestures.matches(type, config) } ?: type

    /** The v2 type behind a coordinate step's assistant name; null for any other name. */
    fun screenType(name: String): String? = screenNames.entries.firstOrNull { it.value == name }?.key
}
