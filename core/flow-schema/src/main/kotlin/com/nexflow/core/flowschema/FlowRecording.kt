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
package com.nexflow.core.flowschema

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject

/** What the accessibility service saw about the element the user touched. */
data class RecordedNode(
    val resourceId: String? = null,
    val text: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    /** An input's placeholder ("Enter plate number") — the natural question to ask for its value. */
    val hint: String? = null,
    /**
     * The label inside a tapped row that has none of its own. In a native list (Settings) the
     * tap lands on the whole row; its title is a child.
     */
    val childText: String? = null,
    /**
     * For a switch: the label of the row it sits in ("Use Wi‑Fi hotspot"). Switches carry no
     * label of their own and share IDs across a page; their row tells them apart.
     */
    val rowLabel: String? = null,
    /**
     * The status line under a tapped row's name ("Connected" under a Wi‑Fi network). When no
     * row has that name on replay, the row in this state is used instead: the connected
     * network, whatever it is called where the flow runs.
     */
    val status: String? = null,
)

/** One thing the user did while recording, in the order they did it. */
sealed interface RecordedStep {
    val packageName: String

    /**
     * The first screen of the recording: `url` is set when it was a browser page, and `open` is
     * false when appending to a flow that already brings this screen up.
     */
    data class Start(override val packageName: String, val url: String? = null, val open: Boolean = true) : RecordedStep

    /** `screenTexts`: the labels visible when the user acted — what tells one page from the next. */
    data class Tap(
        override val packageName: String,
        val node: RecordedNode,
        val screenTexts: List<String> = emptyList(),
    ) : RecordedStep

    data class SetText(
        override val packageName: String,
        val node: RecordedNode,
        val text: String,
        val screenTexts: List<String> = emptyList(),
    ) : RecordedStep

    /**
     * A switch turned on or off. Replayed as "make it [checked]", not as a tap, so running the
     * flow again leaves an already-on hotspot on instead of turning it off.
     */
    data class SetChecked(
        override val packageName: String,
        val node: RecordedNode,
        val checked: Boolean,
        val screenTexts: List<String> = emptyList(),
    ) : RecordedStep

    /** A press held long enough to open a menu: an image's "copy", a field's "paste". */
    data class LongPress(
        override val packageName: String,
        val node: RecordedNode,
        val screenTexts: List<String> = emptyList(),
    ) : RecordedStep

    /**
     * The user went to another app on their own (home screen, recents, a gesture), not by tapping
     * something that opened it. Replayed by bringing that app forward as it was left.
     */
    data class SwitchApp(override val packageName: String) : RecordedStep
}

/**
 * A second tap on the same element while the page is still answering the first (a button that
 * shows a spinner, a double click) is one intent, not two: replayed, it would submit twice, and
 * its own wait is satisfied at once by the button the first tap has not yet replaced.
 *
 * Someone who does want the same tap again waits [WINDOW_MS] before it. The window counts from
 * the last tap that was kept, so a burst never stretches it.
 */
object RepeatedTap {
    const val WINDOW_MS = 2_000L

    /**
     * @param previous the step recorded last, taken at [previousAt] (uptime, ms)
     * @param texts the page's labels now. The same page is shown with more or fewer labels
     * while it loads, so one set holding the other counts; two different pages that share a
     * button ("Next" in a wizard) do not.
     */
    fun isRepeat(
        previous: RecordedStep?,
        previousAt: Long,
        packageName: String,
        node: RecordedNode,
        texts: List<String>,
        at: Long,
    ): Boolean {
        if (previous !is RecordedStep.Tap || previous.packageName != packageName || previous.node != node) return false
        if (at - previousAt !in 0 until WINDOW_MS) return false
        val before = previous.screenTexts
        return before.isEmpty() || texts.isEmpty() || before.containsAll(texts) || texts.containsAll(before)
    }
}

/** Whether two recorded nodes are the same input: by ID when either has one, else by class. */
fun RecordedNode.sameField(other: RecordedNode): Boolean =
    if (resourceId != null || other.resourceId != null) resourceId == other.resourceId
    else className == other.className

/**
 * Choosing a suggestion under an input (a browser's autofill list, a search box's completions)
 * fills the field and is seen twice: as a tap on the suggestion, then as the field's new text.
 * Kept as recorded, the flow types a value, taps whatever the list offered that day, and types
 * again — two variables for one field, and a tap that needs the list to be there.
 *
 * What the field ended up holding is the step; the tap that produced it is dropped. A tap is
 * taken for a pick when the field's text changes within [WINDOW_MS] of it, right after the
 * field's own step.
 */
object PickedSuggestion {
    const val WINDOW_MS = 2_000L

    /**
     * Folds a pick into [steps] when [text] is the field [node]'s new content at [at].
     * @param lastTapAt when the tap at the end of [steps] happened (uptime, ms)
     * @return whether it was a pick; [steps] is unchanged if not
     */
    fun merge(
        steps: MutableList<RecordedStep>,
        lastTapAt: Long,
        packageName: String,
        node: RecordedNode,
        text: String,
        at: Long,
    ): Boolean {
        val tap = steps.lastOrNull() as? RecordedStep.Tap ?: return false
        val field = steps.getOrNull(steps.lastIndex - 1) as? RecordedStep.SetText ?: return false
        if (tap.packageName != packageName || field.packageName != packageName || !field.node.sameField(node)) return false
        if (at - lastTapAt !in 0 until WINDOW_MS) return false
        steps.removeAt(steps.lastIndex)
        // The field's own step may have been made before its label was known.
        val kept = if (field.node.hint != null) field.node else node.copy(text = null)
        steps[steps.lastIndex] = field.copy(node = kept, text = text)
        return true
    }
}

/**
 * Turns an on-device recording into a runnable Flow v2 draft. The device already knows each
 * element's ID, so the result needs no AI and no manual calibration for elements that have one.
 *
 * Each UI step is preceded by a wait for its own target, so the flow runs as fast as the screen
 * allows instead of replaying the user's pauses. A tap on a human-verification widget is never
 * replayed: the following wait gets a long timeout so the user can complete it themselves.
 */
object RecordingFlowBuilder {
    const val WAIT_MS = 20_000L
    const val HUMAN_CHECK_WAIT_MS = 180_000L

    /**
     * How long a web page's target must stay present before the step acts on it. A page draws a
     * button before its handlers are attached, and a script that runs on a tap may still be
     * working on the last one; the engine's usual 200 ms is for native screens, which are ready
     * when drawn.
     */
    const val WEB_STABLE_MS = 600L

    val BROWSER_PACKAGES = setOf("com.android.chrome", "com.chrome.beta", "com.chrome.dev")
    private const val MAX_PROMPT = 100
    private const val MAX_LABEL = 40

    private val json = Json { encodeDefaults = false }
    private val humanCheck = Regex("人類|機器人|人机|机器人|human|robot|captcha|ロボット", RegexOption.IGNORE_CASE)
    private val identifier = Regex("[A-Za-z_][A-Za-z0-9_]{0,39}")

    fun isHumanCheck(node: RecordedNode): Boolean =
        listOfNotNull(node.text, node.contentDescription).any(humanCheck::containsMatchIn)

    /**
     * A label that identifies a page across runs: short, and without digits, which are where
     * amounts, times and plates — the parts that change every run — show up.
     */
    fun isStableLabel(text: String): Boolean =
        text.length in 2..MAX_LABEL && text.none(Char::isDigit) && !humanCheck.containsMatchIn(text)

    private val descriptionSeparator = Regex("[,，、]")

    /**
     * Whether [description] is a readout the app assembled from the row's labels plus its live
     * state ("HomeWifi,Connected,Full signal,Secure"), as Settings does for Wi‑Fi and Bluetooth
     * entries. Such a description changes with signal and names one network, so it never
     * identifies the row; [title] is the row's first label.
     */
    fun isComposedDescription(description: String, title: String?): Boolean =
        title != null && description != title && descriptionSeparator.containsMatchIn(description) &&
            description.split(descriptionSeparator).any { it.trim() == title }

    /**
     * @param takenVariables names already used by the flow the steps are appended to.
     * Only steps after [RecordedStep.Start] are kept when the start is not wanted (appending).
     */
    fun build(
        steps: List<RecordedStep>,
        id: String,
        name: String,
        nowIso: String,
        takenVariables: Set<String> = emptySet(),
        newId: () -> String,
    ): FlowJson {
        val actions = mutableListOf<ActionJson>()
        val variables = mutableListOf<VariableJson>()
        val packages = linkedSetOf<String>()
        var waitMs = WAIT_MS
        // The verification widget the user ticked; the next step waits until it is gone.
        var humanCheck: TargetSpec? = null
        // Screen labels at the previous action, and at each target's last use.
        var previousTexts: List<String>? = null
        val screenAtTarget = mutableMapOf<Locator, List<String>>()

        /**
         * "The same element" for `pageCheck`: an element with an ID is that ID however its label
         * was read. The same "NextButton" is a text on one page and a row with a title on the
         * next, which makes two different locators for one button on two pages.
         */
        fun elementKey(primary: Locator): Locator {
            val node = primary as? Locator.Node
            return if (node?.resourceId != null) Locator.Node(node.packageName, resourceId = node.resourceId) else primary
        }

        /**
         * Two pages can share an element (both have a "NextButton"): waiting for it would let the
         * flow act on the page it is leaving. For a target used before, also wait for a label the
         * new page has and neither the page where that target was last used nor the one just
         * before had — or, failing that, for one of that earlier page's labels to disappear.
         */
        fun pageCheck(pkg: String, target: TargetSpec, texts: List<String>): UiPredicate? {
            val earlier = screenAtTarget.put(elementKey(target.primary), texts)
            val before = previousTexts.orEmpty()
            previousTexts = texts
            // Without both screens there is nothing to compare; guessing could wait forever.
            if (earlier.isNullOrEmpty() || texts.isEmpty()) return null
            val node = target.primary as? Locator.Node
            val own = (node?.text ?: node?.descendant?.text)?.value
            fun label(text: String) = TargetSpec(Locator.Node(pkg, text = TextMatch(TextMatchMode.EXACT, text)))
            texts.firstOrNull { it !in earlier && it !in before && it != own && isStableLabel(it) }
                ?.let { return UiPredicate.TargetPresent(label(it)) }
            return earlier.firstOrNull { it !in texts && it != own && isStableLabel(it) }
                ?.let { UiPredicate.TargetAbsent(label(it)) }
        }

        fun add(type: String, config: JsonObject, policy: ActionPolicy? = null, origin: ActionOrigin? = null) {
            actions += ActionJson(newId(), type, config, actions.size, true, policy, origin)
        }

        fun waitFor(pkg: String, target: TargetSpec, texts: List<String>) {
            // A button next to the widget is already on screen before the user ticks it, so its
            // presence alone would let the flow run ahead of them.
            val verified = humanCheck?.takeIf { it.primary.packageName == pkg }?.let(UiPredicate::TargetAbsent)
            add("UI_WAIT", JsonObject(emptyMap()), ActionPolicy(
                preconditions = listOfNotNull(
                    UiPredicate.AppForeground(pkg), verified, pageCheck(pkg, target, texts), UiPredicate.TargetPresent(target),
                ),
                timeoutMs = waitMs,
                stableMs = WEB_STABLE_MS.takeIf { pkg in BROWSER_PACKAGES },
            ))
            waitMs = WAIT_MS
            humanCheck = null
        }

        for (step in steps) {
            when (step) {
                is RecordedStep.Start -> {
                    if (!step.open) continue
                    val url = step.url
                    if (url != null) {
                        add("OPEN_URL", obj("url" to url))
                    } else {
                        // From the app's first screen: an app left on some inner page would
                        // otherwise resume there, where the first recorded target is not.
                        add("OPEN_APP", JsonObject(mapOf(
                            "package_name" to JsonPrimitive(step.packageName),
                            "fresh_start" to JsonPrimitive(true),
                        )))
                    }
                }
                is RecordedStep.Tap -> {
                    if (isHumanCheck(step.node)) {
                        waitMs = HUMAN_CHECK_WAIT_MS
                        humanCheck = target(step.packageName, step.node, editable = false)
                        // The verification page is a page of its own: what follows is compared to it.
                        previousTexts = step.screenTexts
                        continue
                    }
                    packages += step.packageName
                    val target = target(step.packageName, step.node, editable = false)
                    if (target == null) {
                        add("UI_TAP", encode(UiTapConfig(allowClickableAncestor = true)), origin = pending())
                    } else {
                        waitFor(step.packageName, target, step.screenTexts)
                        add("UI_TAP", encode(UiTapConfig(target, allowClickableAncestor = true)))
                    }
                }
                is RecordedStep.SwitchApp -> {
                    // Not fresh_start: the user's next touch is wherever they left that app.
                    add("OPEN_APP", JsonObject(mapOf(
                        "package_name" to JsonPrimitive(step.packageName),
                        "fresh_start" to JsonPrimitive(false),
                    )))
                }
                is RecordedStep.LongPress -> {
                    packages += step.packageName
                    val target = target(step.packageName, step.node, editable = false)
                    if (target == null) {
                        add("UI_LONG_PRESS", encode(UiLongPressConfig()), origin = pending())
                    } else {
                        waitFor(step.packageName, target, step.screenTexts)
                        add("UI_LONG_PRESS", encode(UiLongPressConfig(target)))
                    }
                }
                is RecordedStep.SetChecked -> {
                    packages += step.packageName
                    val target = switchTarget(step.packageName, step.node)
                    if (target == null) {
                        add("UI_SET_CHECKED", encode(UiSetCheckedConfig(step.checked)), origin = pending())
                    } else {
                        waitFor(step.packageName, target, step.screenTexts)
                        add("UI_SET_CHECKED", encode(UiSetCheckedConfig(step.checked, target)))
                    }
                }
                is RecordedStep.SetText -> {
                    packages += step.packageName
                    val variable = variableName(step.node, takenVariables + variables.map { it.name })
                    // Typed values are what changes between runs (a plate, a name): ask for them,
                    // with what was typed while recording as the pre-filled answer.
                    variables += VariableJson(
                        variable, "STRING", JsonPrimitive(step.text),
                        askOnRun = true,
                        prompt = step.node.hint?.trim()?.take(MAX_PROMPT)?.takeIf { it.isNotEmpty() },
                    )
                    val text = "{{$variable}}"
                    val target = target(step.packageName, step.node, editable = true)
                    if (target == null) {
                        add("UI_SET_TEXT", encode(UiSetTextConfig(text)), origin = pending())
                    } else {
                        waitFor(step.packageName, target, step.screenTexts)
                        add("UI_SET_TEXT", encode(UiSetTextConfig(text, target)))
                    }
                }
            }
        }

        val draft = FlowJson(
            schemaVersion = 2,
            id = id,
            name = name,
            description = "",
            tags = emptyList(),
            enabled = false,
            createdAt = nowIso,
            updatedAt = nowIso,
            triggers = listOf(TriggerJson(newId(), "MANUAL", JsonObject(emptyMap()))),
            triggerLogic = "ANY",
            conditions = emptyList(),
            actions = actions,
            variables = variables,
            requirements = null,
            execution = FlowExecution(allowedPackages = packages.toList()),
        )
        // The validator requires the declared requirements to equal the ones the catalog derives.
        // The running app's version is not part of that: it is only a lower bound to check against.
        return draft.copy(requirements = FlowCatalog.bundled.requirementsFor(draft))
    }

    /**
     * The ID and the label together when the element has both: native apps reuse IDs across a
     * list (every Settings title is `android:id/title`), and an ID shared by several elements is
     * ambiguous, which fails the step rather than trying the next locator. A row without a label
     * of its own is found by the title inside it. The label alone backs this up, for a page that
     * renames its IDs. An input's own text is what the user typed, so it never identifies it.
     */
    fun target(pkg: String, node: RecordedNode, editable: Boolean): TargetSpec? {
        fun exact(value: String?) = value?.takeIf { it.isNotBlank() && it.length <= 200 }
            ?.let { TextMatch(TextMatchMode.EXACT, it) }
        val id = node.resourceId?.takeIf { it.isNotBlank() }
        val own = if (editable) null else exact(node.text)
        val description = exact(node.contentDescription)
        val child = if (editable || own != null || description != null) null else exact(node.childText)
        // "The row in the same state" (Connected), tried when the row with that name is not on
        // the page: a list of networks or devices differs per place, the state the user picked
        // from does not. Starts-with also takes "Connected, no internet". When several rows show
        // it, the step fails as ambiguous rather than picking one.
        val status = if (child == null) null else node.status
            ?.takeIf { it.isNotBlank() && it.length <= MAX_LABEL && it != node.childText }
            ?.let { TextMatch(TextMatchMode.STARTS_WITH, it) }
            ?.let { Locator.Node(pkg, text = it) }
        val labelled = when {
            own != null -> Locator.Node(pkg, text = own)
            description != null -> Locator.Node(pkg, contentDescription = description)
            child != null -> Locator.Node(pkg, text = child)
            else -> null
        }
        val primary = when {
            id != null && own != null -> Locator.Node(pkg, resourceId = id, text = own)
            id != null && description != null -> Locator.Node(pkg, resourceId = id, contentDescription = description)
            id != null && child != null -> Locator.Node(pkg, resourceId = id, descendant = Locator.Node(pkg, text = child))
            id != null -> Locator.Node(pkg, resourceId = id)
            else -> labelled
        } ?: return null
        return TargetSpec(primary, listOfNotNull(labelled?.takeIf { it != primary }, status))
    }

    /**
     * The switch inside the clickable row that carries its label. Every Settings switch is
     * `android:id/switch_widget`, so the ID alone is ambiguous; the row's label is not.
     */
    fun switchTarget(pkg: String, node: RecordedNode): TargetSpec? {
        val label = node.rowLabel?.takeIf { it.isNotBlank() && it.length <= 200 }
        val row = label?.let {
            Locator.Node(pkg, clickable = true, descendant = Locator.Node(pkg, text = TextMatch(TextMatchMode.EXACT, it)))
        }
        if (row == null && node.resourceId == null) return null
        return TargetSpec(Locator.Node(pkg, resourceId = node.resourceId, className = node.className, ancestor = row))
    }

    private fun variableName(node: RecordedNode, taken: Set<String>): String {
        val base = node.resourceId?.substringAfterLast('/')?.takeIf(identifier::matches) ?: "input"
        if (base !in taken && base != "input") return base
        return generateSequence(1) { it + 1 }.map { "${base}_$it" }.first { it !in taken }
    }

    private fun pending() = ActionOrigin(bindingStatus = BindingStatus.NEEDS_BINDING)

    private fun obj(vararg pairs: Pair<String, String>) =
        JsonObject(pairs.associate { (k, v) -> k to JsonPrimitive(v) })

    private inline fun <reified T> encode(value: T): JsonObject = json.encodeToJsonElement(value).jsonObject
}
