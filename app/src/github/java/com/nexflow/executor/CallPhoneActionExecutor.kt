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
package com.nexflow.executor

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import com.nexflow.core.automation.LogText

class CallPhoneActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActionExecutor {

    override val supportedType = ActionType.CALL_PHONE

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        // Without a digit there is nothing to dial; the dialer rejects it where the run can't see.
        val number = action.config["number"]?.trim()?.takeIf { it.any(Char::isDigit) }
            ?: return ActionResult.Failure(LogText.of("call_no_number"))

        return runCatching {
            val intent = Intent(Intent.ACTION_CALL, "tel:$number".toUri()).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            context.startActivity(intent)
            ActionResult.Success
        }.getOrElse { failureFrom("call_failed", it) }
    }
}
