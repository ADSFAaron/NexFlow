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
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import com.nexflow.BuildConfig
import com.nexflow.event.AppLaunchEventSource
import com.nexflow.uiautomation.AndroidUiNodeDriver
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class NexFlowAccessibilityService : AccessibilityService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ScreenshotEntryPoint {
        fun screenshotCoordinator(): ScreenshotCoordinator
        fun gestureCoordinator(): GestureCoordinator
        fun uiNodeDriver(): AndroidUiNodeDriver
    }

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private lateinit var coordinator: ScreenshotCoordinator
    private lateinit var gestures: GestureCoordinator
    private lateinit var nodeDriver: AndroidUiNodeDriver
    private var connectionJobs: Job? = null

    override fun onCreate() {
        super.onCreate()
        val entryPoint = EntryPointAccessors
            .fromApplication(applicationContext, ScreenshotEntryPoint::class.java)
        coordinator = entryPoint.screenshotCoordinator()
        gestures = entryPoint.gestureCoordinator()
        nodeDriver = entryPoint.uiNodeDriver()
    }

    override fun onServiceConnected() {
        connectionJobs?.cancel()
        coordinator.connected(this)
        if (BuildConfig.FLAVOR == "github" &&
            serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0
        ) {
            nodeDriver.connected(this)
        }
        connectionJobs = scope.launch {
            for (request in gestures.channel) dispatchStroke(request)
        }
    }

    private fun dispatchStroke(request: GestureCoordinator.GestureRequest) {
        // Consecutive duplicates make a zero-length segment, which StrokeDescription rejects.
        val points = request.points.filterIndexed { i, p ->
            i == 0 || p.x != request.points[i - 1].x || p.y != request.points[i - 1].y
        }
        if (points.isEmpty()) {
            request.result.complete(false)
            return
        }
        val path = android.graphics.Path().apply {
            moveTo(points.first().x, points.first().y)
            points.drop(1).forEach { lineTo(it.x, it.y) }
        }
        val duration = request.durationMs.coerceIn(
            1L,
            android.accessibilityservice.GestureDescription.getMaxGestureDuration(),
        )
        // StrokeDescription throws on coordinates outside the display, and these come straight
        // from user-typed config — a throw here would take the whole service down.
        val gesture = runCatching {
            android.accessibilityservice.GestureDescription.Builder()
                .addStroke(
                    android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, duration),
                )
                .build()
        }.getOrElse {
            request.result.complete(false)
            return
        }
        val dispatched = dispatchGesture(
            gesture,
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    request.result.complete(true)
                }

                override fun onCancelled(gestureDescription: android.accessibilityservice.GestureDescription?) {
                    request.result.complete(false)
                }
            },
            null,
        )
        if (!dispatched) request.result.complete(false)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null && event.eventType and INVALIDATING_EVENTS != 0) nodeDriver.invalidate(this)
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (!pkg.isNullOrBlank() && pkg != applicationContext.packageName) {
                AppLaunchEventSource.emit(pkg)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        nodeDriver.disconnected(this)
        coordinator.disconnected(this)
        connectionJobs?.cancel()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        nodeDriver.disconnected(this)
        coordinator.disconnected(this)
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val INVALIDATING_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
    }
}
