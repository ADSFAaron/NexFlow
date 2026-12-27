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

import android.graphics.Bitmap
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.trigger.TriggerVariables
import com.nexflow.image.FlowImages
import com.nexflow.image.ImageOps
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

/** The picture a step works on: the one it names, else the one the run was started with. */
internal fun sourcePath(action: Action, variables: Map<String, String>): String =
    action.config[ImageEditActionExecutor.KEY_SOURCE]?.takeIf { it.isNotBlank() }
        ?: variables[TriggerVariables.PREFIX + TriggerVariables.IMAGE].orEmpty()

/** Turn, crop, shrink and label a picture, in that order, into a new variable. */
class ImageEditActionExecutor @Inject constructor(
    private val images: FlowImages,
) : ActionExecutor {
    override val supportedType = ActionType.IMAGE_EDIT

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val output = action.config[KEY_OUTPUT]?.trim().orEmpty()
        if (output.isEmpty() || output.startsWith(FlowInterpreter.GLOBAL_PREFIX)) {
            return ActionResult.Failure(LogText.of("image_no_variable"))
        }
        val source = images.resolve(sourcePath(action, variables))
            ?: return ActionResult.Failure(LogText.of("image_no_source"))

        val ratio = ratio(action.config[KEY_CROP], action.config[KEY_CROP_RATIO])
        if (ratio == BAD_RATIO) return ActionResult.Failure(LogText.of("image_bad_value", KEY_CROP_RATIO))
        val maxEdge = action.config[KEY_MAX_EDGE]?.trim().orEmpty().let { text ->
            if (text.isEmpty()) {
                null
            } else {
                text.toIntOrNull()?.takeIf { it > 0 }
                    ?: return ActionResult.Failure(LogText.of("image_bad_value", KEY_MAX_EDGE))
            }
        }
        val degrees = action.config[KEY_ROTATE]?.toIntOrNull() ?: 0
        val position = ImageOps.Position.entries.find { it.name == action.config[KEY_POSITION] }
            ?: ImageOps.Position.BOTTOM_RIGHT
        val size = action.config[KEY_TEXT_SIZE]?.toIntOrNull() ?: DEFAULT_TEXT_SIZE

        val runId = currentCoroutineContext()[RunContext]?.id ?: UUID.randomUUID().toString()
        return withContext(Dispatchers.Default) {
            try {
                var picture = ImageOps.decode(source)
                picture = ImageOps.rotate(picture, degrees)
                if (ratio != null) picture = ImageOps.crop(picture, ratio.first, ratio.second)
                if (maxEdge != null) picture = ImageOps.shrink(picture, maxEdge)
                picture = ImageOps.watermark(picture, action.config[KEY_TEXT].orEmpty(), position, size)
                ensureActive()
                // Lossless, so that editing twice does not degrade: SAVE_IMAGE decides the format.
                val target = images.newFile(runId)
                val written = target.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
                if (!written) return@withContext ActionResult.Failure(LogText.of("image_save_failed"))
                variables[output] = target.absolutePath
                ActionResult.Success
            } catch (_: IOException) {
                ActionResult.Failure(LogText.of("image_unreadable"))
            } catch (_: OutOfMemoryError) {
                ActionResult.Failure(LogText.of("image_too_large"))
            }
        }
    }

    /** @return null to keep the shape, [BAD_RATIO] when a custom ratio cannot be read. */
    private fun ratio(crop: String?, custom: String?): Pair<Int, Int>? {
        val text = when (crop) {
            null, "", CROP_NONE -> return null
            CROP_CUSTOM -> custom.orEmpty()
            else -> crop
        }
        val parts = text.split(':', '：').map { it.trim().toIntOrNull() ?: 0 }
        return if (parts.size == 2 && parts.all { it in 1..MAX_RATIO_PART }) parts[0] to parts[1] else BAD_RATIO
    }

    companion object {
        const val KEY_SOURCE = "source"
        const val KEY_ROTATE = "rotate"
        const val KEY_CROP = "crop"
        const val KEY_CROP_RATIO = "crop_ratio"
        const val KEY_MAX_EDGE = "max_edge"
        const val KEY_TEXT = "text"
        const val KEY_POSITION = "position"
        const val KEY_TEXT_SIZE = "text_size"
        const val KEY_OUTPUT = "output_variable"
        const val CROP_NONE = "NONE"
        const val CROP_CUSTOM = "CUSTOM"
        const val DEFAULT_TEXT_SIZE = 5
        private const val MAX_RATIO_PART = 10_000
        private val BAD_RATIO = -1 to -1
    }
}
