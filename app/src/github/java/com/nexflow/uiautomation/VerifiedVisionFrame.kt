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

import com.nexflow.core.automation.ui.CoordinateMapper
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.UiBounds
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.Region
import com.nexflow.service.ScreenshotCapture
import com.nexflow.service.ScreenshotCoordinator
import com.nexflow.service.ScreenshotError
import com.nexflow.service.ScreenshotFrame
import kotlinx.coroutines.delay
import javax.inject.Inject

class VerifiedVisionFrame @Inject constructor(
    private val screenshots: ScreenshotCoordinator,
    private val driver: AndroidUiNodeDriver,
) {
    suspend fun <T> read(
        snapshot: ScreenSnapshot,
        consume: suspend (ScreenshotFrame) -> UiResult<T>,
    ): UiResult<T> {
        repeat(MAX_CAPTURE_ATTEMPTS) { attempt ->
            if (!isCurrent(snapshot)) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            val result = screenshots.withFrame { frame ->
                if (!frame.matches(snapshot) || !isCurrent(snapshot)) return@withFrame UiResult.Failed(UiFailure.STALE_SNAPSHOT)
                val reading = consume(frame)
                if (isCurrent(snapshot)) reading else UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            }
            when (result) {
                is ScreenshotCapture.Success -> return result.value
                is ScreenshotCapture.Failure -> {
                    if (result.reason != ScreenshotError.RATE_LIMITED || attempt == MAX_CAPTURE_ATTEMPTS - 1) {
                        return UiResult.Failed(result.reason.toUiFailure())
                    }
                    delay(1_000)
                }
            }
        }
        return UiResult.Failed(UiFailure.RATE_LIMITED)
    }

    private suspend fun isCurrent(snapshot: ScreenSnapshot): Boolean {
        val current = driver.observe(snapshot.identity.packageName) as? UiResult.Available ?: return false
        return current.value.identity == snapshot.identity
    }

    private fun ScreenshotFrame.matches(snapshot: ScreenSnapshot): Boolean {
        val expected = snapshot.identity
        val display = expected.displayBounds ?: return false
        return displayId == expected.displayId && geometry.rotation == expected.rotation &&
            display.left == 0 && display.top == 0 &&
            display.right == geometry.width && display.bottom == geometry.height &&
            bitmap.width == geometry.width && bitmap.height == geometry.height &&
            capturedAtUptimeMs >= snapshot.capturedAtUptimeMs
    }

    private fun ScreenshotError.toUiFailure() = when (this) {
        ScreenshotError.SERVICE_DISCONNECTED -> UiFailure.SERVICE_DISCONNECTED
        ScreenshotError.SCREEN_LOCKED -> UiFailure.SCREEN_LOCKED
        ScreenshotError.DISPLAY_UNAVAILABLE -> UiFailure.WINDOW_UNAVAILABLE
        ScreenshotError.STALE_SCREEN -> UiFailure.STALE_SNAPSHOT
        ScreenshotError.RATE_LIMITED -> UiFailure.RATE_LIMITED
        ScreenshotError.SECURE_SCREEN -> UiFailure.SECURE_SCREEN
        ScreenshotError.TIMEOUT -> UiFailure.CAPTURE_TIMED_OUT
        ScreenshotError.UNKNOWN -> UiFailure.VISION_UNAVAILABLE
    }

    private companion object {
        const val MAX_CAPTURE_ATTEMPTS = 3
    }
}

internal fun ScreenshotFrame.pixelRegion(snapshot: ScreenSnapshot, roi: Region?): UiBounds? {
    val content = snapshot.identity.contentBounds ?: return null
    val pixelBounds = if (roi == null) content else CoordinateMapper.contentRegion(roi, content) ?: return null
    return pixelBounds.takeIf {
        it.left in 0 until it.right && it.top in 0 until it.bottom && it.right <= bitmap.width && it.bottom <= bitmap.height
    }
}
