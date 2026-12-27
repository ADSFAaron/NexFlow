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
package com.nexflow.ui.store

import android.content.Context
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.ui.flows.detail.config.ActionKind
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info

/** What a personal value is called on screen: the step it sits in, and which of its settings it is. */
internal data class FieldTitle(val step: String, val field: String) {
    override fun toString() = "$step · $field"
}

/**
 * The names the flow editor already shows ("Open app" / "App"), so the author recognises the value
 * from the screen they built it on, not from the type and key the file stores it under.
 *
 * A picker can write more than the one key it is registered under: a shortcut picker also writes the
 * shortcut's name and the app it belongs to. Those are named after the picker ("Shortcut (name)")
 * rather than left as the bare key. Every other setting has a field of its own.
 *
 * Falls back to the stored names for a step this build does not know (a flow written by a newer
 * version) and, for a setting the editor does not show, to the key spelled out.
 */
internal fun fieldTitle(context: Context, candidate: StoreExport.Candidate): FieldTitle {
    val spelledOut = StoreExport.defaultLabel(candidate.key)
    val known = runCatching {
        when (candidate.kind) {
            "trigger" -> TriggerType.valueOf(candidate.stepType).info(context).let { it.label to it.fields }
            "condition" -> ConditionType.valueOf(candidate.stepType).info(context).let { it.label to it.fields }
            "action" -> {
                val type = ActionType.valueOf(candidate.stepType)
                // Only a coordinate step has a personal value under one of these keys.
                val screen = candidate.key in ScreenGestures.keys(type.name)
                ActionKind(type, screen).info(context).let { it.label to it.fields }
            }
            else -> null
        }
    }.getOrNull() ?: return FieldTitle(candidate.stepType, spelledOut)
    val (step, fields) = known

    val own = fields.firstOrNull { it.key == candidate.key }?.label?.cleaned()
    val part = fields.filterIsInstance<ConfigField.ShortcutPicker>().firstNotNullOfOrNull { picker ->
        val template = when (candidate.key) {
            picker.labelKey -> R.string.store_submit_part_name
            picker.packageKey -> R.string.store_submit_part_app
            else -> return@firstNotNullOfOrNull null
        }
        context.getString(template, picker.label.cleaned())
    }
    return FieldTitle(step, own ?: part ?: spelledOut)
}

/**
 * A button's own punctuation ("Choose image…") is not part of what it is a setting for, and neither
 * is "(optional)": the installer has to answer, and would read it as something they may skip.
 */
private fun String.cleaned(): String? =
    replace(OPTIONAL_NOTE, "").trim().removeSuffix("…").trim().takeIf { it.isNotEmpty() }

/** The "(optional)" the editors write after a label, in each language the app has. */
private val OPTIONAL_NOTE = Regex("""\s*[(（](optional|選填|可选|选填|任意)[^)）]*[)）]""")

/**
 * The titles as strings, with a number added where two cards would read the same (two "Open app"
 * steps in one flow), counted in the order the flow lists them. A title that is unique stays bare.
 */
internal fun titlesNumbered(context: Context, titles: List<FieldTitle>): List<String> {
    val total = titles.groupingBy { it }.eachCount()
    val seen = mutableMapOf<FieldTitle, Int>()
    return titles.map { title ->
        if ((total[title] ?: 0) < 2) {
            title.toString()
        } else {
            val n = (seen[title] ?: 0) + 1
            seen[title] = n
            context.getString(R.string.store_submit_repeat, title.toString(), n)
        }
    }
}
