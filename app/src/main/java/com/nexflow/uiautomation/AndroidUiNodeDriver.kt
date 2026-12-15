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
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Point
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.EditText
import com.nexflow.core.automation.ui.DisplayStroke
import com.nexflow.core.automation.ui.NodeCommand
import com.nexflow.core.automation.ui.NodeMatch
import com.nexflow.core.automation.ui.NodeSelector
import com.nexflow.core.automation.ui.ScreenIdentity
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.TapDispatch
import com.nexflow.core.automation.ui.UiBounds
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiNode
import com.nexflow.core.automation.ui.UiNodeDriver
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.GlobalAction
import com.nexflow.core.flowschema.ScrollDirection
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.WindowKind
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.CoroutineContext

@Singleton
class AndroidUiNodeDriver @Inject constructor(
    @ApplicationContext context: Context,
    private val gestureDispatcher: AndroidGestureDispatcher,
) : UiNodeDriver {
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val power = context.getSystemService(PowerManager::class.java)
    private val displays = context.getSystemService(DisplayManager::class.java)
    private val epochs = AtomicLong()
    private val active = AtomicReference<Connection>()

    private class Connection(val service: AccessibilityService, val epoch: Long) {
        val revision = AtomicLong()
    }

    internal fun hasConnection(): Boolean = active.get() != null

    internal fun connected(service: AccessibilityService) {
        active.set(Connection(service, epochs.incrementAndGet()))
    }

    internal fun disconnected(service: AccessibilityService) {
        active.get()?.takeIf { it.service === service }?.let { active.compareAndSet(it, null) }
    }

    internal fun invalidate(service: AccessibilityService) {
        active.get()?.takeIf { it.service === service }?.revision?.incrementAndGet()
    }

    override suspend fun observe(packageName: String): UiResult<ScreenSnapshot> =
        withContext(Dispatchers.IO) {
            val connection = active.get() ?: return@withContext UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
            capture(connection, packageName, currentCoroutineContext())
        }

    override suspend fun foregroundPackage(): String? = withContext(Dispatchers.IO) {
        val connection = active.get() ?: return@withContext null
        connection.service.rootInActiveWindow?.useNode { it.packageName?.toString() }
    }

    override suspend fun tap(
        snapshot: ScreenSnapshot,
        target: TargetSpec,
        allowClickableAncestor: Boolean,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<TapDispatch> = gestureDispatcher.withIdle {
        guardedDispatch(
            snapshot, target, acceptsFreshSnapshot, onDispatchStarted,
            select = { fresh, node -> NodeSelector.clickTarget(fresh, node, allowClickableAncestor) },
            perform = { node, match, begin ->
                node.request(AccessibilityNodeInfo.ACTION_CLICK, null, begin) {
                    TapDispatch(match.candidateCount, match.occurrence)
                }
            },
        )
    }

    override suspend fun global(
        snapshot: ScreenSnapshot,
        action: GlobalAction,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> = gestureDispatcher.withIdle {
        val connection = active.get() ?: return@withIdle UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
        if (connection.epoch != snapshot.identity.serviceEpoch || snapshotExpired(snapshot)) {
            return@withIdle UiResult.Failed(UiFailure.STALE_SNAPSHOT)
        }
        val observed = withContext(Dispatchers.IO) {
            capture(connection, snapshot.identity.packageName, currentCoroutineContext())
        }
        if (observed is UiResult.Failed) return@withIdle observed
        val fresh = (observed as UiResult.Available).value
        if (fresh.identity != snapshot.identity) return@withIdle UiResult.Failed(UiFailure.STALE_SNAPSHOT)
        if (!acceptsFreshSnapshot(fresh)) return@withIdle UiResult.Failed(UiFailure.PRECONDITION_FAILED)
        withContext(Dispatchers.Main.immediate) {
            dispatchGlobal(connection, fresh, action, currentCoroutineContext(), onDispatchStarted)
        }
    }

    private fun dispatchGlobal(
        connection: Connection,
        snapshot: ScreenSnapshot,
        action: GlobalAction,
        context: CoroutineContext,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> {
        connectionFailure(connection)?.let { return it }
        val root = connection.service.rootInActiveWindow ?: return UiResult.Failed(UiFailure.WINDOW_UNAVAILABLE)
        return root.useNode {
            val identity = identify(connection, root, snapshot.identity.packageName)
            if (identity is UiResult.Failed) return@useNode identity
            if ((identity as UiResult.Available).value != snapshot.identity ||
                snapshotExpired(snapshot) || connection.revision.get() != snapshot.identity.revision
            ) return@useNode UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            context.ensureActive()
            connectionFailure(connection)?.let { return@useNode it }
            if (action == GlobalAction.IME_ENTER) {
                val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                    ?: return@useNode UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
                return@useNode focused.useNode {
                    if (!focused.refresh() || !focused.belongsTo(snapshot.identity.packageName) ||
                        focused.windowId != snapshot.identity.windowId || !focused.isFocused ||
                        !focused.isEditable || !focused.isEnabled || !focused.isVisibleToUser
                    ) UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
                    else focused.request(AccessibilityAction.ACTION_IME_ENTER.id, null, onDispatchStarted) { }
                }
            }
            val systemAction = action.platformId() ?: return@useNode UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
            if (connection.service.systemActions.none { it.id == systemAction }) {
                return@useNode UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
            }
            onDispatchStarted()
            try {
                if (connection.service.performGlobalAction(systemAction)) UiResult.Available(Unit)
                else UiResult.Failed(UiFailure.DISPATCH_REJECTED)
            } catch (_: IllegalStateException) {
                UiResult.Failed(UiFailure.OUTCOME_UNKNOWN)
            }
        }
    }

    private fun GlobalAction.platformId(): Int? = when (this) {
        GlobalAction.BACK -> AccessibilityService.GLOBAL_ACTION_BACK
        GlobalAction.HOME -> AccessibilityService.GLOBAL_ACTION_HOME
        GlobalAction.RECENTS -> AccessibilityService.GLOBAL_ACTION_RECENTS
        GlobalAction.DISMISS_NOTIFICATION_SHADE ->
            if (Build.VERSION.SDK_INT >= 31) AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE else null
        GlobalAction.IME_ENTER -> null
    }

    override suspend fun gesture(
        snapshot: ScreenSnapshot,
        guard: TargetSpec,
        strokes: List<DisplayStroke>,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> {
        val description = buildPlatformGesture(strokes, snapshot.identity.displayId)
            ?: return UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
        return gestureDispatcher.execute { permit ->
            val service = active.get()?.service
                ?: return@execute UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
            guardedDispatch(
                snapshot, guard, acceptsFreshSnapshot, onDispatchStarted,
                select = { _, node -> node.takeIf { it.visible && it.enabled } },
                perform = { _, _, begin ->
                    permit.send(service, description, strokes.maxOf { it.startMs + it.durationMs }, begin)
                },
            )
        }
    }

    override suspend fun perform(
        snapshot: ScreenSnapshot,
        target: TargetSpec,
        command: NodeCommand,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
    ): UiResult<Unit> = gestureDispatcher.withIdle {
        guardedDispatch(
            snapshot, target, acceptsFreshSnapshot, onDispatchStarted,
            select = { screen, node ->
                // A settings switch is often drawn inside its row and toggled by the row's click;
                // the switch itself is not clickable. Click the nearest row that is.
                if (command == NodeCommand.ToggleChecked && !node.clickable) {
                    NodeSelector.clickTarget(screen, node, allowClickableAncestor = true)
                } else if (command == NodeCommand.ShowOnScreen) {
                    // The point is to reach a node that is not visible yet.
                    node
                } else {
                    node.takeIf { it.visible && it.enabled }
                }
            },
            perform = { node, match, begin ->
                when (command) {
                    NodeCommand.Focus -> if (match.node.editable && !match.node.focused) {
                        node.request(AccessibilityNodeInfo.ACTION_FOCUS, null, begin) { }
                    } else UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
                    is NodeCommand.SetText -> if (match.node.editable && match.node.focused) {
                        val args = Bundle().apply {
                            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, command.text)
                        }
                        node.request(AccessibilityNodeInfo.ACTION_SET_TEXT, args, begin) { }
                    } else UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
                    // `node` is the switch or, when it is not clickable, its clickable row (above).
                    NodeCommand.ToggleChecked -> if (match.node.checked != null) {
                        node.request(AccessibilityNodeInfo.ACTION_CLICK, null, begin) { }
                    } else UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
                    is NodeCommand.Scroll -> node.scroll(command.direction, begin)
                    NodeCommand.ShowOnScreen -> node.request(AccessibilityAction.ACTION_SHOW_ON_SCREEN.id, null, begin) { }
                }
            },
        )
    }

    private suspend fun <T> guardedDispatch(
        snapshot: ScreenSnapshot,
        target: TargetSpec,
        acceptsFreshSnapshot: (ScreenSnapshot) -> Boolean,
        onDispatchStarted: () -> Unit,
        select: (ScreenSnapshot, UiNode) -> UiNode?,
        perform: (AccessibilityNodeInfo, NodeMatch, () -> Unit) -> UiResult<T>,
    ): UiResult<T> = withContext(Dispatchers.IO) {
        val connection = active.get()
        if (connection?.epoch != snapshot.identity.serviceEpoch) {
            return@withContext UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
        }
        if (target.primary.window != WindowKind.APP) {
            return@withContext UiResult.Failed(UiFailure.UNSUPPORTED_WINDOW)
        }
        if (snapshotExpired(snapshot) || connection.revision.get() != snapshot.identity.revision) {
            return@withContext UiResult.Failed(UiFailure.STALE_SNAPSHOT)
        }
        val observed = capture(connection, target.primary.packageName, currentCoroutineContext())
        if (observed is UiResult.Failed) return@withContext observed
        val fresh = (observed as UiResult.Available).value
        if (fresh.identity != snapshot.identity) return@withContext UiResult.Failed(UiFailure.STALE_SNAPSHOT)
        if (!acceptsFreshSnapshot(fresh)) return@withContext UiResult.Failed(UiFailure.PRECONDITION_FAILED)

        val previous = NodeSelector.resolve(snapshot, target)
        if (previous is UiResult.Failed) return@withContext previous
        val before = (previous as UiResult.Available).value
        val resolution = NodeSelector.resolve(fresh, target)
        if (resolution is UiResult.Failed) return@withContext resolution
        val resolved = (resolution as UiResult.Available).value
        if (before != resolved) return@withContext UiResult.Failed(UiFailure.STALE_SNAPSHOT)

        val actionNode = select(fresh, resolved.node)
            ?: return@withContext UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE, resolved.candidateCount)
        withContext(Dispatchers.Main.immediate) {
            dispatch(connection, fresh, resolved.node, actionNode, currentCoroutineContext()) { node ->
                perform(node, resolved, onDispatchStarted)
            }
        }
    }

    private fun capture(
        connection: Connection,
        packageName: String,
        context: CoroutineContext,
    ): UiResult<ScreenSnapshot> {
        connectionFailure(connection)?.let { return it }
        val startedAt = SystemClock.uptimeMillis()
        val root = connection.service.rootInActiveWindow ?: return UiResult.Failed(UiFailure.WINDOW_UNAVAILABLE)
        return root.useNode {
            val identity = identify(connection, root, packageName)
            if (identity is UiResult.Failed) return@useNode identity
            val screen = (identity as UiResult.Available).value
            val nodes = NodeRead(context, packageName, startedAt + SNAPSHOT_BUDGET_MS)
            if (!nodes.read(root)) return@useNode UiResult.Failed(UiFailure.SNAPSHOT_INCOMPLETE)
            connectionFailure(connection)?.let { return@useNode it }
            if (connection.revision.get() != screen.revision) return@useNode UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            UiResult.Available(ScreenSnapshot(screen, SystemClock.uptimeMillis(), nodes.nodes.toList()))
        }
    }

    private fun <T> dispatch(
        connection: Connection,
        snapshot: ScreenSnapshot,
        selected: UiNode,
        actionNode: UiNode,
        context: CoroutineContext,
        perform: (AccessibilityNodeInfo) -> UiResult<T>,
    ): UiResult<T> {
        connectionFailure(connection)?.let { return it }
        if (snapshotExpired(snapshot)) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
        val root = connection.service.rootInActiveWindow ?: return UiResult.Failed(UiFailure.WINDOW_UNAVAILABLE)
        return root.useNode {
            val identity = identify(connection, root, snapshot.identity.packageName)
            if (identity is UiResult.Failed) return@useNode identity
            if ((identity as UiResult.Available).value != snapshot.identity) {
                return@useNode UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            }

            // Reacquire both handles in the active window immediately before dispatch. A changed
            // label, bounds, enabled state or tree path invalidates the observed click target.
            val selectionStillMatches = withNodeAt(root, selected.path, 0, context) {
                it.refresh() && it.belongsTo(snapshot.identity.packageName) && it.project(selected.path) == selected
            } == true
            if (!selectionStillMatches) return@useNode UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            withNodeAt(root, actionNode.path, 0, context) { node ->
                if (!node.refresh() || !node.belongsTo(snapshot.identity.packageName) ||
                    node.project(actionNode.path) != actionNode
                ) {
                    return@withNodeAt UiResult.Failed(UiFailure.STALE_SNAPSHOT)
                }
                context.ensureActive()
                connectionFailure(connection)?.let { return@withNodeAt it }
                if (snapshotExpired(snapshot) || connection.revision.get() != snapshot.identity.revision) {
                    return@withNodeAt UiResult.Failed(UiFailure.STALE_SNAPSHOT)
                }
                perform(node)
            } ?: UiResult.Failed(UiFailure.STALE_SNAPSHOT)
        }
    }

    private fun identify(
        connection: Connection,
        root: AccessibilityNodeInfo,
        packageName: String,
    ): UiResult<ScreenIdentity> {
        if (root.packageName?.toString() != packageName) return UiResult.Failed(UiFailure.WRONG_WINDOW)
        val window = root.window ?: return UiResult.Failed(UiFailure.WINDOW_UNAVAILABLE)
        try {
            if (window.displayId != Display.DEFAULT_DISPLAY || window.type != AccessibilityWindowInfo.TYPE_APPLICATION) {
                return UiResult.Failed(UiFailure.UNSUPPORTED_WINDOW)
            }
            if (!window.isActive) return UiResult.Failed(UiFailure.WRONG_WINDOW)
            val display = displays?.getDisplay(window.displayId) ?: return UiResult.Failed(UiFailure.WINDOW_UNAVAILABLE)
            val rotation = display.rotation
            @Suppress("DEPRECATION") // We need the physical display bounds, including the system bars.
            val displaySize = Point().also(display::getRealSize)
            val bounds = Rect().also(window::getBoundsInScreen)
            val content = Rect().also(root::getBoundsInScreen)
            val contentBounds = content.takeIf { it.intersect(bounds) && !it.isEmpty }?.toUiBounds()
            return UiResult.Available(ScreenIdentity(
                connection.epoch, connection.revision.get(), window.id, packageName,
                window.displayId, rotation * 90, bounds.toUiBounds(), contentBounds,
                UiBounds(0, 0, displaySize.x, displaySize.y),
            ))
        } finally {
            @Suppress("DEPRECATION")
            window.recycle()
        }
    }

    private fun connectionFailure(connection: Connection): UiResult.Failed? = when {
        active.get() !== connection -> UiResult.Failed(UiFailure.SERVICE_DISCONNECTED)
        keyguard?.isKeyguardLocked != false || power?.isInteractive != true -> UiResult.Failed(UiFailure.SCREEN_LOCKED)
        else -> null
    }

    private fun snapshotExpired(snapshot: ScreenSnapshot): Boolean =
        SystemClock.uptimeMillis() - snapshot.capturedAtUptimeMs >= SNAPSHOT_LIFETIME_MS

    private companion object {
        const val SNAPSHOT_BUDGET_MS = 1_500L
        const val SNAPSHOT_LIFETIME_MS = 3_000L
    }
}

private class NodeRead(
    private val context: CoroutineContext,
    private val packageName: String,
    private val deadlineMs: Long,
) {
    val nodes = mutableListOf<UiNode>()
    private var visited = 0

    fun read(node: AccessibilityNodeInfo, path: List<Int> = emptyList()): Boolean {
        context.ensureActive()
        if (path.size > 100 || ++visited > 10_000 || SystemClock.uptimeMillis() >= deadlineMs) return false
        if (!node.belongsTo(packageName)) return true
        nodes += node.project(path)
        for (index in 0 until node.childCount) {
            context.ensureActive()
            if (SystemClock.uptimeMillis() >= deadlineMs) return false
            val child = node.getChild(index) ?: return false
            if (!child.useNode { read(it, path + index) }) return false
        }
        return true
    }
}

private fun AccessibilityNodeInfo.belongsTo(packageName: String): Boolean =
    this.packageName?.toString() == packageName && !isPassword &&
        (Build.VERSION.SDK_INT < 34 || !isAccessibilityDataSensitive)

private fun AccessibilityNodeInfo.project(path: List<Int>) = UiNode(
    path = path,
    resourceId = viewIdResourceName,
    text = when {
        isEditable && isShowingHintText -> ""
        text == null && isEditable && className?.toString() == EditText::class.java.name -> ""
        else -> text?.toString()
    },
    contentDescription = contentDescription?.toString(),
    className = className?.toString(),
    bounds = Rect().also(::getBoundsInScreen).toUiBounds(),
    visible = isVisibleToUser,
    enabled = isEnabled,
    clickable = isClickable && actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK },
    checked = if (isCheckable) {
        if (Build.VERSION.SDK_INT >= 36) {
            when (checked) {
                AccessibilityNodeInfo.CHECKED_STATE_TRUE -> true
                AccessibilityNodeInfo.CHECKED_STATE_FALSE -> false
                else -> null
            }
        } else @Suppress("DEPRECATION") isChecked
    } else null,
    selected = isSelected,
    editable = isEditable,
    focused = isFocused,
)

private fun AccessibilityNodeInfo.scroll(direction: ScrollDirection, begin: () -> Unit): UiResult<Unit> {
    if (!isScrollable) return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
    val (requested, opposite) = when (direction) {
        ScrollDirection.DOWN -> AccessibilityAction.ACTION_SCROLL_DOWN to AccessibilityAction.ACTION_SCROLL_UP
        ScrollDirection.UP -> AccessibilityAction.ACTION_SCROLL_UP to AccessibilityAction.ACTION_SCROLL_DOWN
        ScrollDirection.RIGHT -> AccessibilityAction.ACTION_SCROLL_RIGHT to AccessibilityAction.ACTION_SCROLL_LEFT
        ScrollDirection.LEFT -> AccessibilityAction.ACTION_SCROLL_LEFT to AccessibilityAction.ACTION_SCROLL_RIGHT
    }
    if (actionList.none { it.id == requested.id } && actionList.any { it.id == opposite.id }) {
        return UiResult.Failed(UiFailure.SCROLL_BOUNDARY)
    }
    return request(requested.id, null, begin) { }
}

private inline fun <T> AccessibilityNodeInfo.request(
    actionId: Int,
    arguments: Bundle?,
    onDispatchStarted: () -> Unit,
    result: () -> T,
): UiResult<T> {
    if (actionList.none { it.id == actionId }) return UiResult.Failed(UiFailure.UNSUPPORTED_ACTION)
    onDispatchStarted()
    return try {
        if (performAction(actionId, arguments)) UiResult.Available(result())
        else UiResult.Failed(UiFailure.DISPATCH_REJECTED)
    } catch (_: IllegalStateException) {
        UiResult.Failed(UiFailure.OUTCOME_UNKNOWN)
    }
}

private fun Rect.toUiBounds() = UiBounds(left, top, right, bottom)

private fun <T> withNodeAt(
    node: AccessibilityNodeInfo,
    path: List<Int>,
    depth: Int,
    context: CoroutineContext,
    block: (AccessibilityNodeInfo) -> T,
): T? {
    context.ensureActive()
    if (depth == path.size) return block(node)
    return node.getChild(path[depth])?.useNode { withNodeAt(it, path, depth + 1, context, block) }
}

@Suppress("DEPRECATION")
private inline fun <T> AccessibilityNodeInfo.useNode(block: (AccessibilityNodeInfo) -> T): T =
    try {
        block(this)
    } finally {
        recycle()
    }
