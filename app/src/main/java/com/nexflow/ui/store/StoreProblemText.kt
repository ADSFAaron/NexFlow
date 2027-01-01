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
import com.nexflow.store.tools.StoreValidator.Finding
import com.nexflow.store.tools.StoreValidator.Reason
import com.nexflow.ui.flows.detail.config.info

/**
 * Why the store would refuse, in the app's language: "Step 1 · Send SMS · Phone number: …".
 * Null for a finding with no [Finding.reason]; its own line is all there is to show.
 */
internal fun storeProblemText(context: Context, finding: Finding): String? {
    val reason = finding.reason ?: return null
    val sentence = context.getString(reason.message, finding.detail.orEmpty())
    val where = stepName(context, finding) ?: return sentence
    return context.getString(R.string.store_problem_line, where, sentence)
}

private fun stepName(context: Context, finding: Finding): String? {
    val index = finding.index ?: return null
    val type = finding.type ?: return null
    val (position, info) = when (finding.kind) {
        "trigger" -> R.string.store_problem_trigger to
            runCatching { TriggerType.valueOf(type) }.getOrNull()?.info(context)?.let { it.label to it.fields }
        "condition" -> R.string.store_problem_condition to
            ConditionType.fromId(type)?.info(context)?.let { it.label to it.fields }
        "action" -> R.string.store_problem_action to
            runCatching { ActionType.valueOf(type) }.getOrNull()?.info(context)?.let { it.label to it.fields }
        else -> return null
    }
    val step = context.getString(position, index + 1, info?.first ?: type)
    val field = info?.second?.firstOrNull { it.key == finding.key }?.label
    return if (field == null) step else "$step · $field"
}

private val Reason.message: Int
    get() = when (this) {
        Reason.PERSONAL_DATA -> R.string.store_problem_personal_data
        Reason.PERSONAL_FROM_VARIABLE -> R.string.store_problem_personal_variable
        Reason.OUTSIDE_DATA -> R.string.store_problem_outside_data
        Reason.STEP_NOT_TAKEN -> R.string.store_problem_step_not_taken
        Reason.FOUND_BY_POSITION -> R.string.store_problem_by_position
        Reason.OTHER_WINDOW -> R.string.store_problem_other_window
        Reason.APP_NOT_NAMED -> R.string.store_problem_app_not_named
        Reason.APP_OFF_LIMITS -> R.string.store_problem_app_off_limits
        Reason.TEXT_BUILT -> R.string.store_problem_text_built
        Reason.URL_MISSING -> R.string.store_problem_url_missing
        Reason.URL_NOT_HTTPS -> R.string.store_problem_url_not_https
        Reason.URL_HOST_BUILT -> R.string.store_problem_url_host_built
        Reason.URL_USER_INFO -> R.string.store_problem_url_user_info
        Reason.URL_NOT_PUBLIC -> R.string.store_problem_url_not_public
        Reason.CHOICE_FROM_VARIABLE -> R.string.store_problem_choice_variable
        Reason.VARIABLE_NAME_BUILT -> R.string.store_problem_variable_name
        Reason.GLOBAL_UNDECLARED -> R.string.store_problem_global
        Reason.REGEX_TOO_LONG -> R.string.store_problem_regex_long
        Reason.REGEX_INVALID -> R.string.store_problem_regex_invalid
        Reason.NEEDS_TARGET -> R.string.store_problem_needs_target
    }
