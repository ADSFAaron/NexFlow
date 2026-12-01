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

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.service.ScreenshotCapture
import com.nexflow.service.ScreenshotCoordinator
import com.nexflow.service.ScreenshotError
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

class ScreenshotActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
    private val coordinator: ScreenshotCoordinator,
) : ActionExecutor {
    override val supportedType = ActionType.SCREENSHOT

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult =
        when (val result = coordinator.withFrame { saveToGallery(it.bitmap) }) {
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

    private suspend fun saveToGallery(bitmap: Bitmap): Boolean = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "NexFlow_${System.currentTimeMillis()}.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Screenshots")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }

        val uri = try {
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        } catch (_: SecurityException) {
            null
        } ?: return@withContext false
        var committed = false
        try {
            val written = resolver.openOutputStream(uri)?.use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            } == true
            if (!written) return@withContext false
            ensureActive()
            val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
            committed = resolver.update(uri, publish, null, null) == 1
            committed
        } catch (_: IOException) {
            false
        } catch (_: SecurityException) {
            false
        } finally {
            if (!committed) runCatching { resolver.delete(uri, null, null) }
        }
    }
}
