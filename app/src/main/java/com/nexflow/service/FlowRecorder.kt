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
import android.widget.Toast
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.nexflow.BuildConfig
import com.nexflow.R
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.RecordedNode
import com.nexflow.core.flowschema.RecordedStep
import com.nexflow.core.flowschema.RecordingFlowBuilder
import com.nexflow.core.flowschema.PickedSuggestion
import com.nexflow.core.flowschema.RepeatedTap
import com.nexflow.core.flowschema.sameField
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
import java.text.ParsePosition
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
        /** Steps of the last recording that found no element to point at, left for the user to bind. */
        val unbound: Int = 0,
    )

    private val mutableState = MutableStateFlow(State())
    val state = mutableState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val steps = mutableListOf<RecordedStep>()
    private var connection: AccessibilityService? = null
    private var overlay: RecordingOverlay? = null
    private var ignored: Set<String> = emptySet()
    private var mode: Mode = Mode.NewFlow
    // The labels of the most recent screen, for a tap whose page was already gone when it arrived.
    private var lastScreen: List<String> = emptyList()
    private var lastScreenPackage: String? = null
    private var lastScreenAt = 0L
    // Whether that screen was the browser's tab switcher, whose cards are not part of any page.
    private var lastScreenInTabSwitcher = false
    // When the last kept tap happened, to tell a repeat of it from a new one; see [RepeatedTap].
    private var lastTapAt = 0L
    private val switches = AppSwitchTracker()

    @Synchronized
    fun connected(service: AccessibilityService) {
        connection = service
        mutableState.value = mutableState.value.copy(available = true)
    }

    @Synchronized
    fun disconnected(service: AccessibilityService) {
        if (connection !== service) return
        val wasRecording = mutableState.value.recording
        removeOverlay()
        connection = null
        steps.clear()
        mutableState.value = State()
        // The service going away (the user switched it off) ends a recording with nothing saved;
        // without a word the floating bar just vanishes and the steps are gone.
        if (wasRecording) {
            Toast.makeText(context, R.string.recording_interrupted, Toast.LENGTH_LONG).show()
        }
    }

    /** Starts recording; the user then switches to the app to automate. */
    @Synchronized
    fun start(mode: Mode = Mode.NewFlow): Boolean {
        val service = connection ?: return false
        if (mutableState.value.recording) return false
        this.mode = mode
        steps.clear()
        lastScreen = emptyList()
        lastScreenPackage = null
        lastScreenAt = 0L
        lastScreenInTabSwitcher = false
        lastTapAt = 0L
        switches.reset()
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
        if (recorded.none { it.isAction }) return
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
        mutableState.value = mutableState.value.copy(savedFlowId = null, newFlow = false, failed = false, unbound = 0)
    }

    @Synchronized
    fun record(service: AccessibilityService, event: AccessibilityEvent) {
        if (!mutableState.value.recording || connection !== service) return
        val pkg = event.packageName?.toString() ?: return
        if (BuildConfig.DEBUG && event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_VIEW_SCROLLED
        ) {
            // Content changes are left out: they fill the log buffer within seconds.
            val node = event.source
            val bounds = node?.let { android.graphics.Rect().also(it::getBoundsInScreen) }
            Log.d(TAG, "event ${AccessibilityEvent.eventTypeToString(event.eventType)} pkg=$pkg " +
                "class=${event.className} source=${node?.viewIdResourceName ?: (node != null)} bounds=$bounds " +
                "children=${node?.childCount} labels=${node?.let { rowLabels(it, 3) }} " +
                "text=${event.text} ignored=${pkg in ignored}")
        }
        if (pkg in ignored) {
            // The home screen, recents and the system UI are not recorded, but passing through
            // them is how the user got to another app. NexFlow's own overlay does not count.
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && pkg != service.packageName) {
                switches.onSystemWindow()
            }
            return
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) switches.onWindow(pkg, event.eventTime)
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) {
            refreshScreen(service, pkg, event.eventTime)
            return
        }
        // A tap that opens another page can arrive after its page is gone: the element is then
        // no longer readable, but the event still names its class and carries its texts.
        val rawSource: AccessibilityNodeInfo? = event.source
        if (rawSource?.isPassword == true || event.isPassword) return
        // Picking a tab in the browser's tab switcher is how the user got to the page, not part of
        // it: a replay opens the address itself, and would wait for a tab card that is not there.
        // The card may already be gone when the event arrives, so the last screen counts too.
        if (pkg in BROWSERS &&
            (rawSource?.let(::insideTabSwitcher) == true || lastScreenInTabSwitcher && lastScreenPackage == pkg)
        ) return
        // Some apps (LINE's friend picker) report a tapped row as the whole screen's root. Its
        // first label is then the header's "Back", and any switch in it is the first on the page:
        // neither says what was tapped, so only the event's own texts are used.
        val source = rawSource?.takeUnless { coversScreen(service, it) }
        val eventTexts = event.text.mapNotNull { text ->
            text?.toString()?.trim()?.takeIf { label -> label.isNotEmpty() && label.length <= 40 }
        }
        val eventText = eventTexts.firstOrNull()
        val node = source?.toRecordedNode()?.let {
            when {
                source.isEditable && it.hint == null -> it.copy(hint = fieldLabel(source))
                // A tapped list row reports itself, not its title: keep the title to find it by.
                !source.isEditable && it.text == null && it.contentDescription == null ->
                    it.copy(childText = rowTitle(source) ?: eventText)
                // A Wi‑Fi or Bluetooth entry: "Name,Connected,Full signal" is not a label. Keep
                // its name and its status; the replay tries the name, then the row in that state.
                !source.isEditable && it.text == null && it.contentDescription != null -> {
                    val labels = rowLabels(source, 2).ifEmpty { eventTexts.take(2) }
                    if (RecordingFlowBuilder.isComposedDescription(it.contentDescription.orEmpty(), labels.firstOrNull())) {
                        it.copy(contentDescription = null, childText = labels.first(), status = labels.getOrNull(1))
                    } else {
                        it
                    }
                }
                else -> it
            }
        } ?: event.contentDescription?.toString()?.takeIf { it.isNotBlank() }.let { description ->
            val composed = description != null && RecordingFlowBuilder.isComposedDescription(description, eventText)
            RecordedNode(
                className = event.className?.toString(),
                contentDescription = description.takeUnless { composed },
                childText = eventText,
                status = eventTexts.getOrNull(1)?.takeIf { composed },
            )
        }
        // The browser's own toolbar (address bar, tabs) is not part of the page being automated.
        if (isBrowserToolbar(pkg, node.resourceId)) return
        // The page the user acted on: read now while it is still showing, else the last one seen.
        val texts = if (rawSource != null) screenTexts(service, pkg) else lastScreen.takeIf { lastScreenPackage == pkg }.orEmpty()

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_LONG_CLICKED -> {
                enter(service, pkg, event.eventTime)
                steps += RecordedStep.LongPress(pkg, node, texts)
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                enter(service, pkg, event.eventTime)
                if (source?.isEditable == true) {
                    // Tapping a field records a text step even if nothing is typed: the user may
                    // already know the value and fill the variable in afterwards. Typing replaces it.
                    val last = steps.lastOrNull()
                    if (last !is RecordedStep.SetText || last.packageName != pkg || !last.node.sameField(node)) {
                        val current = source.text?.toString().takeUnless { source.isShowingHintText }.orEmpty()
                        steps += RecordedStep.SetText(pkg, node.copy(text = null), current, texts)
                    }
                } else {
                    val switch = source?.let(::switchIn)
                    if (switch != null) {
                        // A switch, or a row that toggles one: record the state it was set to.
                        steps += RecordedStep.SetChecked(pkg, switchNode(switch, source), switch.isOn(), texts)
                    } else if (RepeatedTap.isRepeat(steps.lastOrNull(), lastTapAt, pkg, node, texts, event.eventTime)) {
                        // Same element, same page, moments later: a double tap or an impatient
                        // tap on a button that is still working. Replayed, it would act twice.
                        Log.d(TAG, "repeated tap dropped")
                        return
                    } else {
                        steps += RecordedStep.Tap(pkg, node, texts)
                        lastTapAt = event.eventTime
                    }
                }
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                if (source == null || !source.isEditable || source.isShowingHintText) return
                val text = source.text?.toString() ?: return
                enter(service, pkg, event.eventTime)
                val last = steps.lastOrNull()
                // One entry per field, holding what it ended up as — not one per keystroke.
                if (last is RecordedStep.SetText && last.packageName == pkg && last.node.sameField(node)) {
                    steps[steps.lastIndex] = last.copy(text = text)
                } else if (PickedSuggestion.merge(steps, lastTapAt, pkg, node, text, event.eventTime)) {
                    // The field was filled by choosing a suggestion under it (autofill): that tap
                    // is not a step of its own, and the field is still one input.
                    Log.d(TAG, "suggestion pick folded into its field")
                } else {
                    steps += RecordedStep.SetText(pkg, node.copy(text = null), text, texts)
                }
            }
            else -> return
        }
        val count = steps.count { it.isAction }
        mutableState.value = mutableState.value.copy(steps = count)
        val touched = steps.lastOrNull()
        // Say what was just captured, so the user can see each action land.
        overlay?.recorded(count, describe(touched))
        // Binding needs one element; the first real touch is it. A verification widget is not.
        if (mode is Mode.Bind && (touched is RecordedStep.SetText || touched is RecordedStep.SetChecked ||
                touched is RecordedStep.LongPress ||
                touched is RecordedStep.Tap && !RecordingFlowBuilder.isHumanCheck(touched.node))
        ) stop()
    }

    /** Something the user did, as opposed to the bookkeeping steps around it. */
    private val RecordedStep.isAction get() = this !is RecordedStep.Start && this !is RecordedStep.SwitchApp

    /**
     * Called before each recorded step: decides where the flow starts, and adds a step bringing
     * [pkg] forward when the user got there by switching apps rather than by tapping.
     */
    private fun enter(service: AccessibilityService, pkg: String, at: Long) {
        begin(service, pkg)
        val launchable = service.packageManager.getLaunchIntentForPackage(pkg) != null
        // A screen nothing recorded led to (a share sheet, say): keep the gap visible as a step
        // to bind later, instead of a flow that silently skips it.
        switches.missedActionIn(pkg, launchable)?.let { steps += RecordedStep.Tap(it, RecordedNode(), emptyList()) }
        if (switches.beforeStep(pkg, at, launchable)) steps += RecordedStep.SwitchApp(pkg)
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
            defaultName(context, Date()),
            Instant.now().toString(), takenVariables,
        ) { UUID.randomUUID().toString() }

    /** @return the new flow's id. */
    private suspend fun saveNew(recorded: List<RecordedStep>): String {
        val id = UUID.randomUUID().toString()
        val json = buildFlow(recorded, id, emptySet())
        val errors = FlowSchemaValidator.validate(
            json, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME,
        ).filter { it.isError }
        require(errors.isEmpty()) { errors.joinToString { it.field } }
        check(repository.insertIfAbsent(json.toDomain()))
        countUnbound(json)
        return id
    }

    private fun countUnbound(json: com.nexflow.core.flowschema.FlowJson) {
        val pending = json.actions.count { it.origin?.bindingStatus == BindingStatus.NEEDS_BINDING }
        mutableState.value = mutableState.value.copy(unbound = pending)
    }

    private suspend fun append(flowId: String, recorded: List<RecordedStep>): String {
        val current = checkNotNull(repository.getById(flowId))
        val json = buildFlow(recorded, flowId, current.variables.map { it.name }.toSet())
        check(repository.updateExisting(flowId) { it.appendRecording(json) })
        countUnbound(json)
        return flowId
    }

    private suspend fun bind(target: Mode.Bind, recorded: List<RecordedStep>): String {
        val touched = recorded.first { it.isAction }
        val spec = requireNotNull(
            when (touched) {
                is RecordedStep.Tap -> RecordingFlowBuilder.target(touched.packageName, touched.node, editable = false)
                is RecordedStep.LongPress -> RecordingFlowBuilder.target(touched.packageName, touched.node, editable = false)
                is RecordedStep.SetText -> RecordingFlowBuilder.target(touched.packageName, touched.node, editable = true)
                is RecordedStep.SetChecked -> RecordingFlowBuilder.switchTarget(touched.packageName, touched.node)
                is RecordedStep.Start, is RecordedStep.SwitchApp -> error("unreachable")
            },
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
        fun RecordedNode.label() = (text ?: contentDescription ?: childText ?: hint
            ?: resourceId?.substringAfterLast('/') ?: className?.substringAfterLast('.')).orEmpty().take(30)
        return when (step) {
            is RecordedStep.Tap -> if (RecordingFlowBuilder.isHumanCheck(step.node)) {
                context.getString(R.string.recording_overlay_check)
            } else {
                context.getString(R.string.recording_overlay_tap, step.node.label())
            }
            is RecordedStep.SetText -> context.getString(R.string.recording_overlay_text, step.node.label())
            is RecordedStep.SetChecked -> context.getString(
                if (step.checked) R.string.recording_overlay_switch_on else R.string.recording_overlay_switch_off,
                (step.node.rowLabel ?: step.node.label()).take(30),
            )
            is RecordedStep.LongPress -> context.getString(R.string.recording_overlay_long_press, step.node.label())
            // Added before the step it leads to, so it is never the one just captured.
            is RecordedStep.Start, is RecordedStep.SwitchApp, null -> ""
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
            // A Wi‑Fi or Bluetooth entry: its name and state differ per place and run, and a
            // network name is not something to put in a file that may be shared.
            val description = node.contentDescription?.toString()
            if (description != null && RecordingFlowBuilder.isComposedDescription(description, rowTitle(node))) continue
            val toolbar = isBrowserToolbar(pkg, node.viewIdResourceName)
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

    /** The switch [tapped] is, or the one inside it when a whole row toggles its switch. */
    private fun switchIn(tapped: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (tapped.isCheckable) return tapped
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        for (i in tapped.childCount - 1 downTo 0) tapped.getChild(i)?.let(stack::addLast)
        var visited = 0
        while (stack.isNotEmpty() && visited < 30) {
            val node = stack.removeLast()
            visited++
            if (node.isCheckable) return node
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let(stack::addLast)
        }
        return null
    }

    private fun AccessibilityNodeInfo.isOn(): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= 36) checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE
        else @Suppress("DEPRECATION") isChecked

    /**
     * The switch with the label of the clickable row it sits in, found by walking up to that row:
     * the row is what a replay matches on, since every Settings switch shares one ID.
     */
    private fun switchNode(switch: AccessibilityNodeInfo, tapped: AccessibilityNodeInfo): RecordedNode {
        var row: AccessibilityNodeInfo? = if (tapped.isClickable && tapped != switch) tapped else switch.parent
        var hops = 0
        while (row != null && !row.isClickable && hops < 4) {
            row = row.parent
            hops++
        }
        return RecordedNode(
            resourceId = switch.viewIdResourceName?.takeIf { it.isNotBlank() },
            className = switch.className?.toString(),
            rowLabel = row?.let(::rowTitle),
        )
    }

    /** Keeps [lastScreen] current while the screen changes, at most every [SCREEN_REFRESH_MS]. */
    private fun refreshScreen(service: AccessibilityService, pkg: String, at: Long) {
        if (pkg == lastScreenPackage && at - lastScreenAt < SCREEN_REFRESH_MS) return
        val switcher = pkg in BROWSERS &&
            service.rootInActiveWindow?.findAccessibilityNodeInfosByViewId(BrowserTabSwitcher.probeId(pkg))
                .orEmpty().isNotEmpty()
        lastScreenInTabSwitcher = switcher
        // The other tabs' titles are not this flow's page, and must not end up in what it keeps.
        val texts = if (switcher) emptyList() else screenTexts(service, pkg)
        if (texts.isEmpty()) {
            if (switcher) {
                lastScreen = emptyList()
                lastScreenPackage = pkg
                lastScreenAt = at
            }
            return
        }
        lastScreen = texts
        lastScreenPackage = pkg
        lastScreenAt = at
    }

    /** Whether [node] sits in the browser's tab switcher: some ancestor is one of its own views. */
    private fun insideTabSwitcher(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 12) {
            if (BrowserTabSwitcher.isSwitcherView(node.packageName?.toString().orEmpty(), current.viewIdResourceName)) return true
            current = current.parent
            hops++
        }
        return false
    }

    /** The first label inside [row], in reading order: a list row's title, a button's caption. */
    private fun rowTitle(row: AccessibilityNodeInfo): String? = rowLabels(row, 1).firstOrNull()

    /** The first [max] labels inside [row], in reading order: a list row's title, then its summary. */
    private fun rowLabels(row: AccessibilityNodeInfo, max: Int): List<String> {
        val labels = mutableListOf<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        for (i in row.childCount - 1 downTo 0) row.getChild(i)?.let(stack::addLast)
        var visited = 0
        while (stack.isNotEmpty() && visited < 50 && labels.size < max) {
            val node = stack.removeLast()
            visited++
            if (!node.isEditable && !node.isPassword) {
                (node.text ?: node.contentDescription)?.toString()?.trim()
                    ?.takeIf { it.isNotEmpty() && it.length <= 40 }?.let(labels::add)
            }
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let(stack::addLast)
        }
        return labels
    }


    /**
     * NexFlow, the status bar, and the home screens: none of them is part of what is automated.
     * A home screen is the default one, or any other that has no app icon of its own (a phone's
     * stock launcher). Settings also answers the home intent (its boot-time FallbackHome) but is
     * an app users automate, so having an icon keeps a non-default handler recordable.
     */
    private fun ignoredPackages(service: AccessibilityService): Set<String> {
        val pm = service.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val default = pm.resolveActivity(home, 0)?.activityInfo?.packageName
        val iconless = pm.queryIntentActivities(home, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .filter { pm.getLaunchIntentForPackage(it) == null }
        return setOfNotNull(service.packageName, "com.android.systemui", default) + iconless
    }

    /**
     * The browser's own chrome — address bar, tab strip, menu — as opposed to its share sheet and
     * context menus, which carry the same package prefix but are things the user acts on.
     */
    /** Whether [node] is as big as the screen: a window's root, not an element of it. */
    private fun coversScreen(service: AccessibilityService, node: AccessibilityNodeInfo): Boolean {
        val bounds = android.graphics.Rect().also(node::getBoundsInScreen)
        val screen = service.resources.displayMetrics
        return bounds.width() >= screen.widthPixels * 0.8 && bounds.height() >= screen.heightPixels * 0.6
    }

    private fun isBrowserToolbar(pkg: String, resourceId: String?): Boolean {
        if (pkg !in BROWSERS || resourceId == null) return false
        val name = resourceId.substringAfter("$pkg:id/", missingDelimiterValue = "")
        return name.isNotEmpty() && BROWSER_TOOLBAR_PREFIXES.any { name.startsWith(it) }
    }

    private fun AccessibilityNodeInfo.toRecordedNode() = RecordedNode(
        resourceId = viewIdResourceName?.takeIf { it.isNotBlank() },
        text = text?.toString()?.takeIf { it.isNotBlank() },
        contentDescription = contentDescription?.toString()?.takeIf { it.isNotBlank() },
        className = className?.toString(),
        hint = hintText?.toString()?.takeIf { it.isNotBlank() },
    )

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun flowRecorder(): FlowRecorder
    }

    companion object {
        private fun nameFormat() = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

        /** What a new recording is called until the user names it: "Recorded" and when. */
        internal fun defaultName(context: Context, at: Date): String =
            context.getString(R.string.recording_flow_name, nameFormat().format(at))

        /** Whether [name] is still [defaultName]'s: nothing but the word and a date and time. */
        internal fun isDefaultName(context: Context, name: String): Boolean {
            val (before, after) = context.getString(R.string.recording_flow_name, "\n").split("\n")
            if (!name.startsWith(before) || !name.endsWith(after) || name.length <= before.length + after.length) return false
            val date = name.substring(before.length, name.length - after.length)
            val end = ParsePosition(0)
            return nameFormat().parse(date, end) != null && end.index == date.length
        }

        private const val TAG = "FlowRecorder"
        private const val MAX_SCREEN_NODES = 800
        private const val SCREEN_REFRESH_MS = 400L
        private const val MAX_SCREEN_TEXTS = 80
        private val BROWSERS = RecordingFlowBuilder.BROWSER_PACKAGES
        private val BROWSER_TOOLBAR_PREFIXES = listOf(
            "url_bar", "location_bar", "toolbar", "control_container", "tab_switcher", "tab_strip",
            "menu_button", "home_button", "bottom_toolbar", "bottom_container", "search_box",
        )

        fun from(context: Context): FlowRecorder =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).flowRecorder()
    }
}
