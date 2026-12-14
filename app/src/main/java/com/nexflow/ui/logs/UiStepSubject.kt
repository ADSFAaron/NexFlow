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
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStep
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiPredicates
import com.nexflow.ui.flows.detail.TargetText
import kotlinx.serialization.json.Json

/**
 * What a screen step was doing, in words: "Wait for “Share image” to appear", “Share image”.
 *
 * Read from the step's own logged config, not from the flow as it is now — the run log describes
 * the run that happened, and the flow may have been edited since. That config is only kept when
 * detailed logging is on, so without it a step has no subject and the row stays as it was.
 */
internal object UiStepSubject {
    private val json = Json { ignoreUnknownKeys = true }
    private const val TARGET_KEY = "target"

    private val targeted = setOf(
        ActionType.UI_TAP, ActionType.UI_LONG_PRESS, ActionType.UI_SCROLL_TO, ActionType.UI_QUERY,
        ActionType.UI_SET_CHECKED, ActionType.UI_SET_TEXT,
    )

    fun of(context: Context, step: ExecutionStep): String? {
        val config = step.resolvedConfig ?: return null
        return when (step.actionType) {
            ActionType.UI_WAIT, ActionType.UI_ASSERT -> line(config, FlowInterpreter.PRECONDITIONS_KEY)
                ?.let(UiPredicates::decode)
                ?.let { TargetText.waitFor(context, it) }
            in targeted -> line(config, TARGET_KEY)
                ?.let { runCatching { json.decodeFromString<TargetSpec>(it) }.getOrNull() }
                ?.let { TargetText.target(context, it) }
            else -> null
        }
    }

    /** The value of `key: value` in a logged config; a value is one line, as the logger writes it. */
    private fun line(config: String, key: String): String? =
        config.lineSequence().firstOrNull { it.startsWith("$key: ") }?.removePrefix("$key: ")
}
