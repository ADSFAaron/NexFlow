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
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.image.saveToGallery
import com.nexflow.service.ScreenshotCapture
import com.nexflow.service.ScreenshotCoordinator
import com.nexflow.service.ScreenshotError
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class ScreenshotActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val coordinator: ScreenshotCoordinator,
) : ActionExecutor {
    override val supportedType = ActionType.SCREENSHOT

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult =
        when (val result = coordinator.withFrame { saveToGallery(context, it.bitmap, "Pictures/Screenshots") }) {
            is ScreenshotCapture.Success ->
                if (result.value) ActionResult.Success else ActionResult.Failure(LogText.of("screenshot_failed"))
            is ScreenshotCapture.Failure -> {
                if (result.reason == ScreenshotError.SERVICE_DISCONNECTED && result.platformCode == null) {
                    ActionResult.Failure(LogText.of("needs_accessibility", ActionType.SCREENSHOT))
                } else {
                    val detail = result.platformCode?.let { "${result.reason.name} ($it)" } ?: result.reason.name
                    ActionResult.Failure(LogText.of("screenshot_capture_failed", detail))
                }
            }
        }
}
