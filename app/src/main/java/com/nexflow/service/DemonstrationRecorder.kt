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

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.nexflow.core.flowschema.DemonstrationCapture
import com.nexflow.core.flowschema.DemonstrationEventKind
import com.nexflow.core.flowschema.DemonstrationGeometry
import com.nexflow.core.flowschema.DemonstrationSession
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DemonstrationRecorder @Inject constructor() {
    data class State(
        val connected: Boolean = false,
        val recording: Boolean = false,
        val capture: DemonstrationCapture? = null,
    )

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    private var connection: NexFlowAccessibilityService? = null
    private var session: DemonstrationSession? = null
    private var activePackage: String? = null
    private val timeout = Handler(Looper.getMainLooper())
    private val finishAtDeadline = Runnable(::stop)

    @Synchronized
    fun connected(service: NexFlowAccessibilityService) {
        if (connection !== service) stop()
        connection = service
        mutableState.value = mutableState.value.copy(connected = true)
    }

    @Synchronized
    fun disconnected(service: NexFlowAccessibilityService) {
        if (connection !== service) return
        connection = null
        stop()
        mutableState.value = mutableState.value.copy(connected = false)
    }

    @Synchronized
    fun start(packageName: String): Boolean {
        val service = connection ?: return false
        if (session != null || packageName == service.packageName) return false
        val now = SystemClock.uptimeMillis()
        session = try {
            DemonstrationSession(setOf(packageName), now)
        } catch (_: IllegalArgumentException) {
            return false
        }
        activePackage = packageName
        timeout.postDelayed(finishAtDeadline, DemonstrationSession.MAX_DURATION_MS)
        mutableState.value = State(connected = true, recording = true)
        return true
    }

    @Synchronized
    fun stop() {
        val current = session ?: return
        timeout.removeCallbacks(finishAtDeadline)
        session = null
        activePackage = null
        mutableState.value = State(connected = connection != null, capture = current.stop(SystemClock.uptimeMillis()))
    }

    @Synchronized
    fun discard() {
        timeout.removeCallbacks(finishAtDeadline)
        session = null
        activePackage = null
        mutableState.value = State(connected = connection != null)
    }

    @Synchronized
    fun record(service: NexFlowAccessibilityService, event: AccessibilityEvent) {
        val active = session ?: return
        if (connection !== service) return
        if (!active.isActive(SystemClock.uptimeMillis())) {
            stop()
            return
        }
        val kind = when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> DemonstrationEventKind.WINDOW_CHANGED
            AccessibilityEvent.TYPE_VIEW_CLICKED -> DemonstrationEventKind.CLICK
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> DemonstrationEventKind.SCROLL
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> DemonstrationEventKind.TEXT_CHANGED
            else -> return
        }
        val packageName = event.packageName?.toString() ?: return
        if (packageName != activePackage) return
        if (service.getSystemService(KeyguardManager::class.java)?.isDeviceLocked != false ||
            service.getSystemService(PowerManager::class.java)?.isInteractive != true
        ) return
        val geometry = if (kind == DemonstrationEventKind.WINDOW_CHANGED) {
            findDisplayGeometry(service, event.windowId)
        } else null
        active.record(event.eventTime, packageName, event.windowId, kind, geometry)
    }

    private fun findDisplayGeometry(service: NexFlowAccessibilityService, windowId: Int): DemonstrationGeometry? {
        @Suppress("DEPRECATION")
        val windows = service.windows
        val displayId = try {
            windows.firstOrNull { it.id == windowId }?.displayId
        } finally {
            windows.forEach { it.recycle() }
        } ?: return null
        val display = service.getSystemService(DisplayManager::class.java)?.getDisplay(displayId) ?: return null
        if (display.state != Display.STATE_ON) return null
        @Suppress("DEPRECATION")
        val size = Point().also(display::getRealSize)
        if (size.x <= 0 || size.y <= 0) return null
        return DemonstrationGeometry(displayId, size.x, size.y, display.rotation * 90)
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun demonstrationRecorder(): DemonstrationRecorder
    }

    companion object {
        fun from(context: Context): DemonstrationRecorder =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).demonstrationRecorder()
    }
}
