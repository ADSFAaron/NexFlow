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

import android.content.Context
import com.nexflow.R
import com.nexflow.ui.flows.detail.config.ConfigField

/**
 * "Volume: 50% → 100%" for each changed config key, worded the way the step's own editor words it.
 *
 * A key no field of [fields] owns (a step type this build can't configure) keeps its raw name:
 * hiding a change the user is about to save would be worse than an unfriendly one.
 */
internal fun fieldChangeLines(
    context: Context,
    fields: List<ConfigField>,
    changedKeys: List<String>,
    before: Map<String, String>,
    after: Map<String, String>,
): List<String> = changedKeys.map { key ->
    val field = fields.firstOrNull { it.owns(key) }
    val label = field?.label ?: key
    val old = field?.describe(context, key, before) ?: before[key].orEmpty()
    val new = field?.describe(context, key, after) ?: after[key].orEmpty()
    context.getString(R.string.ai_diff_field_change, label, old, new)
}.distinct() // a number and its unit, or a shortcut and its package, read as one line

private fun ConfigField.owns(key: String): Boolean = when (this) {
    // Display-only and helper fields store nothing under their own key.
    is ConfigField.InfoText, is ConfigField.ScreenCoordinatePicker, is ConfigField.CurrentLocationButton -> false
    is ConfigField.UnitSlider -> key == this.key || key == unitKey
    is ConfigField.ShortcutPicker -> key == this.key || key == labelKey || key == packageKey
    else -> key == this.key
}

/** The value as the editor shows it; null where the stored text already is what was typed. */
private fun ConfigField.describe(context: Context, key: String, values: Map<String, String>): String? =
    when (this) {
        is ConfigField.Dropdown -> {
            val stored = values[key] ?: default
            options.firstOrNull { it.first == stored }?.second ?: stored
        }
        is ConfigField.Toggle ->
            context.getString(if (values[key] == "true") R.string.opt_on else R.string.opt_off)
        is ConfigField.Slider -> values[key]?.let { "$it$unit" }.orEmpty()
        is ConfigField.UnitSlider -> {
            val unitId = values[unitKey] ?: defaultUnit
            val unit = units.firstOrNull { it.id == unitId }
            val number = values[this.key].orEmpty()
            // A suffix such as "%" says more than the unit's name; without one, name the unit.
            when {
                unit == null -> number
                unit.suffix.isNotEmpty() -> "$number${unit.suffix}"
                else -> "$number ${unit.displayLabel}"
            }
        }
        // The stored value is an intent: URI; the label is what the user picked.
        is ConfigField.ShortcutPicker -> values[labelKey].orEmpty()
        else -> null
    }
