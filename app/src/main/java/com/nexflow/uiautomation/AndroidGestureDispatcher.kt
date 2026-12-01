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

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.SystemClock
import androidx.annotation.MainThread
import com.nexflow.core.automation.ui.DisplayStroke
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/** Holds exclusive use of Android's gesture API through callback completion or quarantine. */
@Singleton
class AndroidGestureDispatcher @Inject constructor() {
    private val mutex = Mutex()
    private val active = AtomicReference<Connection>()
    private val epochs = AtomicLong()
    private val blocked = AtomicLong(-1)

    internal class Connection(val service: AccessibilityService, val epoch: Long)

    internal fun connected(service: AccessibilityService) {
        active.set(Connection(service, epochs.incrementAndGet()))
    }

    internal fun disconnected(service: AccessibilityService) {
        active.get()?.takeIf { it.service === service }?.let { active.compareAndSet(it, null) }
    }

    internal suspend fun <T> withIdle(block: suspend () -> UiResult<T>): UiResult<T> = mutex.withLock {
        currentCoroutineContext().ensureActive()
        val connection = active.get() ?: return@withLock UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
        if (blocked.get() == connection.epoch) return@withLock UiResult.Failed(UiFailure.GESTURES_BLOCKED)
        block()
    }

    internal suspend fun execute(
        launch: suspend (Permit) -> UiResult<Unit>,
    ): UiResult<Unit> = mutex.withLock {
        currentCoroutineContext().ensureActive()
        val connection = active.get() ?: return@withLock UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
        if (blocked.get() == connection.epoch) return@withLock UiResult.Failed(UiFailure.GESTURES_BLOCKED)
        val permit = Permit(connection)
        try {
            when (val result = launch(permit)) {
                is UiResult.Failed -> result
                is UiResult.Available -> permit.awaitResult()
            }
        } finally {
            permit.drain()
        }
    }

    internal inner class Permit(private val connection: Connection) {
        private var pending: Pending? = null

        @MainThread
        fun send(
            service: AccessibilityService,
            request: GestureDescription,
            durationMs: Long,
            onDispatchStarted: () -> Unit = {},
        ): UiResult<Unit> {
            if (connection.service !== service || active.get() !== connection) {
                return UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
            }
            if (service.serviceInfo.capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES == 0) {
                return UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
            }
            check(pending == null)
            val completion = CompletableDeferred<Boolean>()
            val callback = object : AccessibilityService.GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    completion.complete(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    completion.complete(false)
                }
            }
            onDispatchStarted()
            pending = Pending(completion, SystemClock.uptimeMillis() + durationMs + CALLBACK_GRACE_MS)
            return try {
                if (service.dispatchGesture(request, callback, null)) {
                    UiResult.Available(Unit)
                } else {
                    pending = null
                    UiResult.Failed(UiFailure.DISPATCH_REJECTED)
                }
            } catch (_: IllegalStateException) {
                UiResult.Failed(UiFailure.OUTCOME_UNKNOWN)
            }
        }

        internal suspend fun awaitResult(): UiResult<Unit> {
            val request = checkNotNull(pending)
            return if (request.await() == true && active.get() === connection) UiResult.Available(Unit)
            else UiResult.Failed(UiFailure.OUTCOME_UNKNOWN)
        }

        internal suspend fun drain() {
            val request = pending ?: return
            if (!request.completion.isCompleted) {
                withContext(NonCancellable) {
                    if (request.await() == null) blocked.set(connection.epoch)
                }
            }
        }
    }

    private data class Pending(val completion: CompletableDeferred<Boolean>, val deadline: Long) {
        suspend fun await(): Boolean? {
            if (completion.isCompleted) return completion.await()
            return withTimeoutOrNull((deadline - SystemClock.uptimeMillis()).coerceAtLeast(0L)) {
                completion.await()
            }
        }
    }

    private companion object {
        const val CALLBACK_GRACE_MS = 750L
    }
}

internal fun buildPlatformGesture(strokes: List<DisplayStroke>, displayId: Int): GestureDescription? =
    try {
        require(strokes.isNotEmpty() && strokes.all { it.points.isNotEmpty() })
        val builder = GestureDescription.Builder().setDisplayId(displayId)
        for (stroke in strokes) {
            val path = Path().apply {
                val first = stroke.points.first()
                moveTo(first.x.toFloat(), first.y.toFloat())
                for (i in 1 until stroke.points.size) {
                    val point = stroke.points[i]
                    if (point != stroke.points[i - 1]) lineTo(point.x.toFloat(), point.y.toFloat())
                }
            }
            builder.addStroke(GestureDescription.StrokeDescription(path, stroke.startMs, stroke.durationMs))
        }
        builder.build()
    } catch (_: IllegalArgumentException) {
        null
    }
