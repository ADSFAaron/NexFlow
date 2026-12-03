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
package com.nexflow.service

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.HardwareBuffer
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import androidx.core.graphics.get
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

enum class ScreenshotError {
    SERVICE_DISCONNECTED,
    SCREEN_LOCKED,
    DISPLAY_UNAVAILABLE,
    STALE_SCREEN,
    RATE_LIMITED,
    SECURE_SCREEN,
    TIMEOUT,
    UNKNOWN,
}

sealed interface ScreenshotCapture<out T> {
    data class Success<T>(val value: T) : ScreenshotCapture<T>
    data class Failure(val reason: ScreenshotError, val platformCode: Int? = null) : ScreenshotCapture<Nothing>
}

data class ScreenshotGeometry(val displayId: Int, val width: Int, val height: Int, val rotation: Int)

/** The bitmap is valid during its consumer callback. Timestamps are on the device uptime clock. */
data class ScreenshotFrame(val bitmap: Bitmap, val capturedAtUptimeMs: Long, val geometry: ScreenshotGeometry) {
    val displayId: Int get() = geometry.displayId
}

@Singleton
class ScreenshotCoordinator @Inject constructor(@ApplicationContext context: Context) {
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val active = AtomicReference<Connection>()
    private val queue = Mutex()
    private var nextCaptureAt = 0L

    private class Connection(val service: AccessibilityService)

    internal fun connected(service: AccessibilityService) {
        active.set(Connection(service))
    }

    internal fun disconnected(service: AccessibilityService) {
        active.get()?.takeIf { it.service === service }?.let { active.compareAndSet(it, null) }
    }

    /** Acquire, decode and release an image without writing it to storage. */
    suspend fun <T> withFrame(consume: suspend (ScreenshotFrame) -> T): ScreenshotCapture<T> {
        val connection = active.get() ?: return ScreenshotCapture.Failure(ScreenshotError.SERVICE_DISCONNECTED)
        val resources = FrameResources()
        try {
            val captured = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) {
                queue.withLock {
                    withContext(Dispatchers.Main.immediate) { request(connection, resources) }
                }
            } ?: return ScreenshotCapture.Failure(ScreenshotError.TIMEOUT)
            if (captured is ScreenshotCapture.Failure) return captured
            val raw = (captured as ScreenshotCapture.Success).value

            val image = withContext(Dispatchers.Default) {
                val hardware = try {
                    Bitmap.wrapHardwareBuffer(raw.buffer, raw.colorSpace)
                } catch (_: IllegalArgumentException) {
                    null
                } ?: return@withContext null
                try {
                    val bitmap = hardware.copy(Bitmap.Config.ARGB_8888, false) ?: return@withContext null
                    resources.bitmap.set(bitmap)
                    if (bitmap.hasVisibleSamples()) bitmap else null
                } finally {
                    hardware.recycle()
                    resources.close(raw.buffer)
                }
            } ?: return ScreenshotCapture.Failure(ScreenshotError.UNKNOWN)

            connectionFailure(connection)?.let { return it }
            currentCoroutineContext().ensureActive()
            if (geometry() != raw.geometry) return ScreenshotCapture.Failure(ScreenshotError.STALE_SCREEN)
            val frame = ScreenshotFrame(image, raw.timestamp, raw.geometry)
            return ScreenshotCapture.Success(consume(frame))
        } finally {
            resources.close()
        }
    }

    private suspend fun request(
        connection: Connection,
        resources: FrameResources,
    ): ScreenshotCapture<PlatformFrame> {
        // The platform refuses captures closer than its minimum interval; wait it out rather than
        // failing, so back-to-back SCREENSHOT steps (or one inside a REPEAT) still succeed.
        val wait = nextCaptureAt - SystemClock.uptimeMillis()
        if (wait > 0) delay(wait)
        connectionFailure(connection)?.let { return it }
        val now = SystemClock.uptimeMillis()
        val display = geometry() ?: return ScreenshotCapture.Failure(ScreenshotError.DISPLAY_UNAVAILABLE)
        nextCaptureAt = now + MIN_CAPTURE_INTERVAL_MS
        return suspendCancellableCoroutine { continuation ->
            try {
                connection.service.takeScreenshot(
                    display.displayId,
                    connection.service.mainExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                            val buffer = result.hardwareBuffer
                            if (!continuation.isActive) {
                                buffer.close()
                                return
                            }
                            val failed = connectionFailure(connection) ?:
                                if (geometry() != display) ScreenshotCapture.Failure(ScreenshotError.STALE_SCREEN) else null
                            if (failed != null) {
                                buffer.close()
                                continuation.resume(failed)
                                return
                            }
                            resources.buffer.set(buffer)
                            continuation.resume(ScreenshotCapture.Success(
                                PlatformFrame(buffer, result.colorSpace, result.timestamp, display),
                            )) { _, _, _ -> resources.close(buffer) }
                        }

                        override fun onFailure(errorCode: Int) {
                            continuation.resume(ScreenshotCapture.Failure(errorCode.toScreenshotError(), errorCode))
                        }
                    },
                )
            } catch (_: SecurityException) {
                continuation.resume(ScreenshotCapture.Failure(ScreenshotError.SERVICE_DISCONNECTED))
            }
        }
    }

    private fun connectionFailure(connection: Connection): ScreenshotCapture.Failure? = when {
        active.get() !== connection -> ScreenshotCapture.Failure(ScreenshotError.SERVICE_DISCONNECTED)
        keyguard?.isKeyguardLocked != false || power?.isInteractive != true ->
            ScreenshotCapture.Failure(ScreenshotError.SCREEN_LOCKED)
        else -> null
    }

    private fun geometry(): ScreenshotGeometry? {
        val display = displays?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val rotation = display.rotation
        @Suppress("DEPRECATION")
        val size = Point().also(display::getRealSize)
        if (rotation != display.rotation || size.x <= 0 || size.y <= 0) return null
        return ScreenshotGeometry(display.displayId, size.x, size.y, rotation * 90)
    }

    private data class PlatformFrame(
        val buffer: HardwareBuffer,
        val colorSpace: ColorSpace,
        val timestamp: Long,
        val geometry: ScreenshotGeometry,
    )

    private class FrameResources {
        val buffer = AtomicReference<HardwareBuffer>()
        val bitmap = AtomicReference<Bitmap>()

        fun close(ownedBuffer: HardwareBuffer) {
            if (buffer.compareAndSet(ownedBuffer, null)) ownedBuffer.close()
        }

        fun close() {
            buffer.getAndSet(null)?.close()
            bitmap.getAndSet(null)?.recycle()
        }
    }

    private companion object {
        const val MIN_CAPTURE_INTERVAL_MS = 1_000L
        const val CAPTURE_TIMEOUT_MS = 5_000L
    }
}

private fun Int.toScreenshotError(): ScreenshotError = when (this) {
    AccessibilityService.ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS -> ScreenshotError.SERVICE_DISCONNECTED
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT -> ScreenshotError.RATE_LIMITED
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_DISPLAY,
    AccessibilityService.ERROR_TAKE_SCREENSHOT_INVALID_WINDOW -> ScreenshotError.DISPLAY_UNAVAILABLE
    AccessibilityService.ERROR_TAKE_SCREENSHOT_SECURE_WINDOW -> ScreenshotError.SECURE_SCREEN
    else -> ScreenshotError.UNKNOWN
}

private fun Bitmap.hasVisibleSamples(): Boolean {
    for (row in 0..8) {
        for (column in 0..8) {
            val pixel = this[(width - 1) * column / 8, (height - 1) * row / 8]
            if (pixel ushr 24 != 0 && pixel and 0x00FFFFFF != 0) return true
        }
    }
    return false
}
