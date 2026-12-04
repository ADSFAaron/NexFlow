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
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import com.nexflow.core.automation.LogText

class OpenAppActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActionExecutor {

    override val supportedType = ActionType.OPEN_APP

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val pkg = action.config["package_name"]?.takeIf { it.isNotBlank() }
            ?: return ActionResult.Failure(LogText.of("app_no_package"))
        val intent = context.packageManager.getLaunchIntentForPackage(pkg)
            ?: return ActionResult.Failure(LogText.of("app_not_found", pkg))
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // A recorded flow replays from the app's first screen. Without this an app already in the
        // background resumes wherever the user left it, and the next step's target is not there.
        if (action.config[KEY_FRESH_START] == "true") intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        return try {
            context.startActivity(intent)
            ActionResult.Success
        } catch (e: Exception) {
            ActionResult.Failure(LogText.of("app_launch_failed", pkg, e.message), e)
        }
    }

    companion object {
        const val KEY_FRESH_START = "fresh_start"
    }
}
