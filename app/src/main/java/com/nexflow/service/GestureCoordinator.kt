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

import android.graphics.PointF
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Bridges the gesture executors (they run in FlowExecutionService) with
 * [NexFlowAccessibilityService] via a buffered Channel — same pattern as
 * [ScreenshotCoordinator].
 */
@Singleton
class GestureCoordinator @Inject constructor() {
    private val connection = AtomicReference<Connection>()

    internal class Connection(val owner: Any)

    internal data class GestureRequest(
        val points: List<PointF>,
        val durationMs: Long,
        val result: CompletableDeferred<Boolean>,
        val connection: Connection,
    )

    internal val channel = Channel<GestureRequest>(Channel.BUFFERED)

    internal fun connected(owner: Any) {
        connection.set(Connection(owner))
    }

    internal fun disconnected(owner: Any) {
        val current = connection.get() ?: return
        if (current.owner !== owner || !connection.compareAndSet(current, null)) return
        while (true) {
            val request = channel.tryReceive().getOrNull() ?: return
            request.result.complete(false)
        }
    }

    internal fun isCurrent(request: GestureRequest): Boolean =
        request.connection === connection.get() && request.result.isActive

    internal suspend fun dispatch(points: List<PointF>, durationMs: Long): Boolean {
        val current = connection.get() ?: return false
        val request = GestureRequest(points, durationMs, CompletableDeferred(), current)
        return try {
            channel.send(request)
            if (isCurrent(request) || request.result.isCompleted) request.result.await() else false
        } finally {
            request.result.cancel()
        }
    }
}
