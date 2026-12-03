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
import com.nexflow.uiautomation.AndroidGestureDispatcher
import com.nexflow.uiautomation.AndroidUiNodeDriver
import com.nexflow.uiautomation.buildPlatformGesture
import com.nexflow.core.automation.ui.DisplayStroke
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.GesturePoint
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
        fun gestureDispatcher(): AndroidGestureDispatcher
        fun uiNodeDriver(): AndroidUiNodeDriver
        fun flowRecorder(): FlowRecorder
    }

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private lateinit var coordinator: ScreenshotCoordinator
    private lateinit var gestures: GestureCoordinator
    private lateinit var gestureDispatcher: AndroidGestureDispatcher
    private lateinit var nodeDriver: AndroidUiNodeDriver
    private var demonstration: DemonstrationRecorder? = null
    private lateinit var recorder: FlowRecorder
    private var connectionJobs: Job? = null

    override fun onCreate() {
        super.onCreate()
        val entryPoint = EntryPointAccessors
            .fromApplication(applicationContext, ScreenshotEntryPoint::class.java)
        coordinator = entryPoint.screenshotCoordinator()
        gestures = entryPoint.gestureCoordinator()
        gestureDispatcher = entryPoint.gestureDispatcher()
        nodeDriver = entryPoint.uiNodeDriver()
        recorder = entryPoint.flowRecorder()
        if (BuildConfig.DEBUG && BuildConfig.APPLICATION_ID.endsWith(".uitest")) {
            demonstration = DemonstrationRecorder.from(this)
        }
    }

    override fun onServiceConnected() {
        connectionJobs?.cancel()
        coordinator.connected(this)
        gestureDispatcher.connected(this)
        gestures.connected(this)
        if (BuildConfig.FLAVOR == "github" &&
            serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_RETRIEVE_WINDOW_CONTENT != 0
        ) {
            nodeDriver.connected(this)
            demonstration?.connected(this)
            // Recording needs click and text events, which only the builds that declare them get.
            val events = AccessibilityEvent.TYPE_VIEW_CLICKED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            if (serviceInfo.eventTypes and events == events) recorder.connected(this)
        }
        connectionJobs = scope.launch {
            for (request in gestures.channel) dispatchStroke(request)
        }
    }

    private suspend fun dispatchStroke(request: GestureCoordinator.GestureRequest) {
        if (!gestures.isCurrent(request) || request.points.isEmpty()) {
            request.result.complete(false)
            return
        }
        val duration = request.durationMs.coerceIn(1L, android.accessibilityservice.GestureDescription.getMaxGestureDuration())
        val stroke = DisplayStroke(request.points.map { GesturePoint(it.x.toDouble(), it.y.toDouble()) }, 0, duration)
        val description = buildPlatformGesture(listOf(stroke), displayId = 0)
        if (description == null) {
            request.result.complete(false)
            return
        }
        try {
            val result = gestureDispatcher.execute { permit ->
                if (!gestures.isCurrent(request)) UiResult.Failed(UiFailure.DISPATCH_REJECTED)
                else permit.send(this@NexFlowAccessibilityService, description, duration)
            }
            request.result.complete(result is UiResult.Available)
        } finally {
            request.result.complete(false)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event != null) {
            if (event.eventType and INVALIDATING_EVENTS != 0) nodeDriver.invalidate(this)
            demonstration?.record(this, event)
            recorder.record(this, event)
        }
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val pkg = event.packageName?.toString()
            if (!pkg.isNullOrBlank() && pkg != applicationContext.packageName) {
                AppLaunchEventSource.emit(pkg)
            }
        }
    }

    override fun onInterrupt() {}

    override fun onUnbind(intent: Intent?): Boolean {
        recorder.disconnected(this)
        demonstration?.disconnected(this)
        nodeDriver.disconnected(this)
        coordinator.disconnected(this)
        gestureDispatcher.disconnected(this)
        gestures.disconnected(this)
        connectionJobs?.cancel()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        recorder.disconnected(this)
        demonstration?.disconnected(this)
        nodeDriver.disconnected(this)
        coordinator.disconnected(this)
        gestureDispatcher.disconnected(this)
        gestures.disconnected(this)
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val INVALIDATING_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
            AccessibilityEvent.TYPE_VIEW_SCROLLED or AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
    }
}
