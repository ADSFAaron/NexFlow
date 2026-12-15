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
package com.nexflow.core.automation.ui

import com.nexflow.core.flowschema.GesturePoint
import com.nexflow.core.flowschema.GlobalAction
import com.nexflow.core.flowschema.ScrollDirection
import com.nexflow.core.flowschema.TargetSpec

data class ScreenIdentity(
    val serviceEpoch: Long,
    val revision: Long,
    val windowId: Int,
    val packageName: String,
    val displayId: Int,
    val rotation: Int,
    val bounds: UiBounds,
    val contentBounds: UiBounds? = null,
    val displayBounds: UiBounds? = null,
)

data class UiBounds(val left: Int, val top: Int, val right: Int, val bottom: Int)

data class UiNode(
    val path: List<Int>,
    val resourceId: String?,
    val text: String?,
    val contentDescription: String?,
    val className: String?,
    val bounds: UiBounds,
    val visible: Boolean,
    val enabled: Boolean,
    val clickable: Boolean,
    val checked: Boolean?,
    val selected: Boolean = false,
    val editable: Boolean = false,
    val focused: Boolean = false,
)

data class ScreenSnapshot(
    val identity: ScreenIdentity,
    val capturedAtUptimeMs: Long,
    val nodes: List<UiNode>,
)

enum class UiFailure {
    SERVICE_DISCONNECTED,
    UNSUPPORTED_WINDOW,
    SCREEN_LOCKED,
    WINDOW_UNAVAILABLE,
    WRONG_WINDOW,
    STALE_SNAPSHOT,
    SNAPSHOT_INCOMPLETE,
    RATE_LIMITED,
    SECURE_SCREEN,
    CAPTURE_TIMED_OUT,
    VISION_UNAVAILABLE,
    ASSET_UNAVAILABLE,
    UNSUPPORTED_LOCATOR,
    NOT_FOUND,
    AMBIGUOUS,
    TARGET_NOT_ACTIONABLE,
    UNSUPPORTED_ACTION,
    SCROLL_BOUNDARY,
    GESTURES_BLOCKED,
    PRECONDITION_FAILED,
    DISPATCH_REJECTED,
    OUTCOME_UNKNOWN,
}

sealed interface UiResult<out T> {
    data class Available<T>(val value: T) : UiResult<T>
    data class Failed(val reason: UiFailure, val candidateCount: Int? = null) : UiResult<Nothing>
}

data class TapDispatch(val candidateCount: Int, val occurrence: Int)

sealed interface NodeCommand {
    data object Focus : NodeCommand
    data class SetText(val text: String) : NodeCommand
    data object ToggleChecked : NodeCommand
    data class Scroll(val direction: ScrollDirection) : NodeCommand

    /** Asks the app to scroll the node into view. Changes where the page is, not what it holds. */
    data object ShowOnScreen : NodeCommand
}

data class DisplayStroke(val points: List<GesturePoint>, val startMs: Long, val durationMs: Long)

/** Window snapshots hold value data only and are revalidated before any platform action. */
interface UiNodeDriver {
    suspend fun observe(packageName: String): UiResult<ScreenSnapshot>

    /**
     * Which app owns the active window right now, or null when none can be read (no service, a
     * secure or locked screen). [observe] only says the wrong app is in front, not which one; a
     * wait that times out uses this to say what it was looking at instead.
     */
    suspend fun foregroundPackage(): String? = null

    suspend fun tap(
        snapshot: ScreenSnapshot,
        target: TargetSpec,
        allowClickableAncestor: Boolean = false,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean = { true },
        onDispatchStarted: () -> Unit = {},
    ): UiResult<TapDispatch>

    suspend fun global(
        snapshot: ScreenSnapshot,
        action: GlobalAction,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> = UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)

    suspend fun gesture(
        snapshot: ScreenSnapshot,
        guard: TargetSpec,
        strokes: List<DisplayStroke>,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> = UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)

    suspend fun perform(
        snapshot: ScreenSnapshot,
        target: TargetSpec,
        command: NodeCommand,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> = UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
}
