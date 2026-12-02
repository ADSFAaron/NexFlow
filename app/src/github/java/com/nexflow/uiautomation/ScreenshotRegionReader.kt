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
package com.nexflow.uiautomation

import android.graphics.Bitmap
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.UiBounds
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiRegionReader
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.Region
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.Base64
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext

class ScreenshotRegionReader @Inject constructor(
    private val frames: VerifiedVisionFrame,
) : UiRegionReader {
    override suspend fun read(snapshot: ScreenSnapshot, regions: List<Region>): UiResult<List<String>> =
        frames.read(snapshot) { frame ->
            val bounds = regions.map {
                frame.pixelRegion(snapshot, it) ?: return@read UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
            }
            if (bounds.sumOf { (it.right - it.left).toLong() * (it.bottom - it.top) } > MAX_PIXELS) {
                return@read UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
            }
            withContext(Dispatchers.Default) {
                UiResult.Available(bounds.map { fingerprint(frame.bitmap, it, coroutineContext) })
            }
        }

    private fun fingerprint(bitmap: Bitmap, region: UiBounds, context: CoroutineContext): String {
        val width = region.right - region.left
        val pixels = IntArray(width)
        val bytes = ByteBuffer.allocate(width * Int.SIZE_BYTES)
        val packed = bytes.asIntBuffer()
        val digest = MessageDigest.getInstance("SHA-256")
        for (y in region.top until region.bottom) {
            context.ensureActive()
            bitmap.getPixels(pixels, 0, width, region.left, y, width, 1)
            packed.clear()
            packed.put(pixels)
            digest.update(bytes.array())
        }
        return Base64.getEncoder().encodeToString(digest.digest())
    }

    private companion object {
        const val MAX_PIXELS = 16_000_000L
    }
}
