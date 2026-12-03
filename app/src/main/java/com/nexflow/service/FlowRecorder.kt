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
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.nexflow.BuildConfig
import com.nexflow.R
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.RecordedNode
import com.nexflow.core.flowschema.RecordedStep
import com.nexflow.core.flowschema.RecordingFlowBuilder
import com.nexflow.data.appendRecording
import com.nexflow.data.bindRecordedTarget
import com.nexflow.data.toDomain
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.time.Instant
import java.util.Date
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Records what the user does in another app and saves it as a runnable flow draft.
 *
 * Unlike a screen recording, the accessibility events carry the element that was touched —
 * its ID and label — which is exactly what a replay needs to find it again. Nothing is uploaded.
 * Password fields are never recorded.
 */
@Singleton
class FlowRecorder @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val repository: FlowRepository,
) {
    /** What a recording is for. */
    sealed interface Mode {
        /** A new flow from the whole recording. */
        data object NewFlow : Mode

        /** Steps added to the end of an existing flow, which already brings the screen up. */
        data class Append(val flowId: String) : Mode

        /** The element the user touches first becomes [actionId]'s target; then recording stops. */
        data class Bind(val flowId: String, val actionId: String) : Mode
    }

    data class State(
        val available: Boolean = false,
        val recording: Boolean = false,
        val steps: Int = 0,
        /** The flow the last recording created or changed, for its screen to pick up once. */
        val savedFlowId: String? = null,
        /** Whether [savedFlowId] is a new flow (the list opens it) or an edited one (its page reports it). */
        val newFlow: Boolean = false,
        val failed: Boolean = false,
    )

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val steps = mutableListOf<RecordedStep>()
    private var connection: AccessibilityService? = null
    private var overlay: RecordingOverlay? = null
    private var ignored: Set<String> = emptySet()
    private var mode: Mode = Mode.NewFlow

    @Synchronized
    fun connected(service: AccessibilityService) {
        connection = service
        mutableState.value = mutableState.value.copy(available = true)
    }

    @Synchronized
    fun disconnected(service: AccessibilityService) {
        if (connection !== service) return
        removeOverlay()
        connection = null
        steps.clear()
        mutableState.value = State()
    }

    /** Starts recording; the user then switches to the app to automate. */
    @Synchronized
    fun start(mode: Mode = Mode.NewFlow): Boolean {
        val service = connection ?: return false
        if (mutableState.value.recording) return false
        this.mode = mode
        steps.clear()
        ignored = ignoredPackages(service)
        mutableState.value = State(available = true, recording = true)
        showOverlay(service)
        return true
    }

    @Synchronized
    fun stop() {
        if (!mutableState.value.recording) return
        removeOverlay()
        val recorded = steps.toList()
        steps.clear()
        mutableState.value = mutableState.value.copy(recording = false, steps = 0)
        if (recorded.none { it !is RecordedStep.Start }) return
        val target = mode
        scope.launch {
            val savedId = runCatching {
                when (target) {
                    Mode.NewFlow -> saveNew(recorded)
                    is Mode.Append -> append(target.flowId, recorded)
                    is Mode.Bind -> bind(target, recorded)
                }
            }.onFailure { Log.w(TAG, "Recording not saved", it) }.getOrNull()
            mutableState.value = mutableState.value.copy(
                savedFlowId = savedId, newFlow = target == Mode.NewFlow, failed = savedId == null,
            )
            returnToApp()
        }
    }

    @Synchronized
    fun consumeSaved() {
        mutableState.value = mutableState.value.copy(savedFlowId = null, newFlow = false, failed = false)
    }

    @Synchronized
    fun record(service: AccessibilityService, event: AccessibilityEvent) {
        if (!mutableState.value.recording || connection !== service) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in ignored) return
        val source = event.source ?: return
        if (source.isPassword) return
        val node = source.toRecordedNode().let { if (source.isEditable && it.hint == null) it.copy(hint = fieldLabel(source)) else it }
        // The browser's own toolbar (address bar, tabs) is not part of the page being automated.
        if (node.resourceId?.startsWith("$pkg:id/") == true && pkg in BROWSERS) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                begin(service, pkg)
                if (source.isEditable) {
                    // Tapping a field records a text step even if nothing is typed: the user may
                    // already know the value and fill the variable in afterwards. Typing replaces it.
                    val last = steps.lastOrNull()
                    if (last !is RecordedStep.SetText || last.packageName != pkg || !last.node.sameField(node)) {
                        val current = source.text?.toString().takeUnless { source.isShowingHintText }.orEmpty()
                        steps += RecordedStep.SetText(pkg, node.copy(text = null), current, screenTexts(service, pkg))
                    }
                } else {
                    steps += RecordedStep.Tap(pkg, node, screenTexts(service, pkg))
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (!source.isEditable || source.isShowingHintText) return
                val text = source.text?.toString() ?: return
                begin(service, pkg)
                val last = steps.lastOrNull()
                // One entry per field, holding what it ended up as — not one per keystroke.
                if (last is RecordedStep.SetText && last.packageName == pkg && last.node.sameField(node)) {
                    steps[steps.lastIndex] = last.copy(text = text)
                } else {
                    steps += RecordedStep.SetText(pkg, node.copy(text = null), text, screenTexts(service, pkg))
                }
            }
            else -> return
        }
        val count = steps.count { it !is RecordedStep.Start }
        mutableState.value = mutableState.value.copy(steps = count)
        val touched = steps.lastOrNull()
        // Say what was just captured, so the user can see each action land.
        overlay?.recorded(count, describe(touched))
        // Binding needs one element; the first real touch is it. A verification widget is not.
        if (mode is Mode.Bind && (touched is RecordedStep.SetText ||
                touched is RecordedStep.Tap && !RecordingFlowBuilder.isHumanCheck(touched.node))
        ) stop()
    }

    /** The first touch decides where the flow starts: this browser page, or this app. */
    private fun begin(service: AccessibilityService, pkg: String) {
        if (steps.any { it is RecordedStep.Start }) return
        val url = if (pkg in BROWSERS) currentUrl(service, pkg) else null
        steps += RecordedStep.Start(pkg, url, open = mode == Mode.NewFlow)
    }

    private fun currentUrl(service: AccessibilityService, pkg: String): String? {
        val root = service.rootInActiveWindow ?: return null
        val bar = root.findAccessibilityNodeInfosByViewId("$pkg:id/url_bar").firstOrNull() ?: return null
        val text = bar.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && ' ' !in it } ?: return null
        return if (text.startsWith("http://") || text.startsWith("https://")) text else "https://$text"
    }

    private fun buildFlow(recorded: List<RecordedStep>, id: String, takenVariables: Set<String>) =
        RecordingFlowBuilder.build(
            recorded, id,
            context.getString(
                R.string.recording_flow_name,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date()),
            ),
            Instant.now().toString(), BuildConfig.VERSION_NAME, takenVariables,
        ) { UUID.randomUUID().toString() }

    /** @return the new flow's id. */
    private suspend fun saveNew(recorded: List<RecordedStep>): String {
        val id = UUID.randomUUID().toString()
        val json = buildFlow(recorded, id, emptySet())
        val errors = FlowSchemaValidator.validate(
            json, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME, expectedVersion = 2,
        ).filter { it.isError }
        require(errors.isEmpty()) { errors.joinToString { it.field } }
        check(repository.insertIfAbsent(json.toDomain()))
        return id
    }

    private suspend fun append(flowId: String, recorded: List<RecordedStep>): String {
        val current = checkNotNull(repository.getById(flowId))
        val json = buildFlow(recorded, flowId, current.variables.map { it.name }.toSet())
        check(repository.updateExisting(flowId) { it.appendRecording(json) })
        return flowId
    }

    private suspend fun bind(target: Mode.Bind, recorded: List<RecordedStep>): String {
        val touched = recorded.first { it is RecordedStep.Tap || it is RecordedStep.SetText }
        val node = when (touched) {
            is RecordedStep.Tap -> touched.node
            is RecordedStep.SetText -> touched.node
            is RecordedStep.Start -> error("unreachable")
        }
        val spec = requireNotNull(
            RecordingFlowBuilder.target(touched.packageName, node, editable = touched is RecordedStep.SetText),
        ) { "The touched element has no ID or label" }
        check(repository.updateExisting(target.flowId) { it.bindRecordedTarget(target.actionId, spec) })
        return target.flowId
    }

    /** Back to NexFlow. Started from the accessibility service, which may bring its app forward. */
    private fun returnToApp() {
        val launcher = connection ?: context
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            runCatching {
                launcher.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
            }
        }
    }

    private fun showOverlay(service: AccessibilityService) {
        removeOverlay()
        val idle = context.getString(
            if (mode is Mode.Bind) R.string.recording_overlay_bind else R.string.recording_overlay_idle,
        )
        overlay = RecordingOverlay.show(service, idle, onStop = ::stop)
    }

    private fun removeOverlay() {
        overlay?.remove()
        overlay = null
    }

    /** One line naming the captured action: "Tap “Next”". */
    private fun describe(step: RecordedStep?): String {
        fun RecordedNode.label() = (text ?: contentDescription ?: hint
            ?: resourceId?.substringAfterLast('/') ?: className?.substringAfterLast('.')).orEmpty().take(30)
        return when (step) {
            is RecordedStep.Tap -> if (RecordingFlowBuilder.isHumanCheck(step.node)) {
                context.getString(R.string.recording_overlay_check)
            } else {
                context.getString(R.string.recording_overlay_tap, step.node.label())
            }
            is RecordedStep.SetText -> context.getString(R.string.recording_overlay_text, step.node.label())
            is RecordedStep.Start, null -> ""
        }
    }

    /**
     * The labels on the page when the user acted, in reading order: how the flow later tells this
     * page from the next one that shares a button. Every label in the tree counts, scrolled into
     * view or not — a replay's page check matches the whole tree, so a label that was merely
     * scrolled into view is not new. Inputs, passwords and a browser's own toolbar are left out;
     * the walk is bounded so a huge page cannot stall the service.
     */
    private fun screenTexts(service: AccessibilityService, pkg: String): List<String> {
        val root = service.rootInActiveWindow?.takeIf { it.packageName?.toString() == pkg } ?: return emptyList()
        val texts = LinkedHashSet<String>()
        val stack = ArrayDeque(listOf(root))
        var visited = 0
        while (stack.isNotEmpty() && visited < MAX_SCREEN_NODES && texts.size < MAX_SCREEN_TEXTS) {
            val node = stack.removeLast()
            visited++
            val toolbar = pkg in BROWSERS && node.viewIdResourceName?.startsWith("$pkg:id/") == true
            if (!toolbar && !node.isEditable && !node.isPassword) {
                node.text?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 }?.let(texts::add)
            }
            // Pushed in reverse so the first child is visited first: document order.
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let(stack::addLast)
        }
        return texts.toList()
    }

    /**
     * What a field is called when it has no placeholder of its own (Chrome reports none for web
     * inputs): the label tied to it, else the nearest text directly above it, as a reader sees it.
     */
    private fun fieldLabel(field: AccessibilityNodeInfo): String? {
        fun AccessibilityNodeInfo.label() = text?.toString()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 40 }
        val tied = if (android.os.Build.VERSION.SDK_INT >= 36) field.labeledByList.firstOrNull()
        else @Suppress("DEPRECATION") field.labeledBy
        tied?.label()?.let { return it }
        val box = android.graphics.Rect().also(field::getBoundsInScreen)
        var scope = field
        repeat(3) { scope = scope.parent ?: return@repeat }
        var best: Pair<Int, String>? = null
        val queue = ArrayDeque(listOf(scope))
        var visited = 0
        while (queue.isNotEmpty() && visited < 200) {
            val node = queue.removeFirst()
            visited++
            val label = node.label()
            if (label != null && !node.isEditable && node.isVisibleToUser) {
                val r = android.graphics.Rect().also(node::getBoundsInScreen)
                val above = r.bottom <= box.top + box.height() / 2 && r.right > box.left && r.left < box.right
                if (above && (best == null || r.bottom > best.first)) best = r.bottom to label
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::addLast)
        }
        return best?.second
    }

    /** NexFlow, the status bar, and every home app: none of them is part of what is automated. */
    private fun ignoredPackages(service: AccessibilityService): Set<String> {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = service.packageManager.queryIntentActivities(home, 0).mapNotNull { it.activityInfo?.packageName }
        return setOf(service.packageName, "com.android.systemui") + launchers
    }

    private fun AccessibilityNodeInfo.toRecordedNode() = RecordedNode(
        resourceId = viewIdResourceName?.takeIf { it.isNotBlank() },
        text = text?.toString()?.takeIf { it.isNotBlank() },
        contentDescription = contentDescription?.toString()?.takeIf { it.isNotBlank() },
        className = className?.toString(),
        hint = hintText?.toString()?.takeIf { it.isNotBlank() },
    )

    private fun RecordedNode.sameField(other: RecordedNode) =
        if (resourceId != null || other.resourceId != null) resourceId == other.resourceId
        else className == other.className

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun flowRecorder(): FlowRecorder
    }

    companion object {
        private const val TAG = "FlowRecorder"
        private const val MAX_SCREEN_NODES = 800
        private const val MAX_SCREEN_TEXTS = 80
        private val BROWSERS = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")

        fun from(context: Context): FlowRecorder =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).flowRecorder()
    }
}
