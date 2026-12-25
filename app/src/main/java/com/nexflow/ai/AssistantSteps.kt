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

import com.nexflow.core.flowschema.LegacyFlowUpgrade
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.core.flowschema.V2Actions
import kotlinx.serialization.json.JsonObject

/** How the steps of a flow are named to the assistant. */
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

    /** Coordinate steps go by their own names, which the assistant's catalog describes. */
    private val screenNames = LegacyFlowUpgrade.screenStepNames.entries.associate { (name, type) -> type to name }

    fun nameOf(type: String, config: JsonObject): String =
        if (ScreenGestures.matches(type, config)) nameOf(type) else type

    /** The name of the screen-coordinate form of [type]. */
    fun nameOf(type: String): String = screenNames[type] ?: type

    /** The v2 type behind a coordinate step's assistant name; null for any other name. */
    fun screenType(name: String): String? = LegacyFlowUpgrade.screenStepNames[name]
}
