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
import android.graphics.Bitmap
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.image.FlowImages
import com.nexflow.image.ImageOps
import com.nexflow.image.saveToGallery
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import javax.inject.Inject

/**
 * Puts a picture in the gallery, re-encoded — the one place a lossy format is applied. What the
 * original file carried besides its pixels (where and when it was taken) does not survive this.
 */
class SaveImageActionExecutor @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val images: FlowImages,
) : ActionExecutor {
    override val supportedType = ActionType.SAVE_IMAGE

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val source = images.resolve(sourcePath(action, variables))
            ?: return ActionResult.Failure(LogText.of("image_no_source"))
        val format = when (action.config[KEY_FORMAT]) {
            FORMAT_PNG -> Bitmap.CompressFormat.PNG
            FORMAT_WEBP -> Bitmap.CompressFormat.WEBP_LOSSY
            else -> Bitmap.CompressFormat.JPEG
        }
        val quality = (action.config[KEY_QUALITY]?.toIntOrNull() ?: DEFAULT_QUALITY).coerceIn(1, 100)
        return try {
            val picture = withContext(Dispatchers.Default) { ImageOps.decode(source) }
            if (saveToGallery(context, picture, FOLDER, format, quality)) {
                ActionResult.Success
            } else {
                ActionResult.Failure(LogText.of("image_save_failed"))
            }
        } catch (_: IOException) {
            ActionResult.Failure(LogText.of("image_unreadable"))
        } catch (_: OutOfMemoryError) {
            ActionResult.Failure(LogText.of("image_too_large"))
        }
    }

    companion object {
        const val KEY_FORMAT = "format"
        const val KEY_QUALITY = "quality"
        const val FORMAT_JPEG = "JPEG"
        const val FORMAT_PNG = "PNG"
        const val FORMAT_WEBP = "WEBP"
        const val DEFAULT_QUALITY = 90
        private const val FOLDER = "Pictures/NexFlow"
    }
}
