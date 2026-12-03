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

    /**
     * @param takenVariables names already used by the flow the steps are appended to.
     * Only steps after [RecordedStep.Start] are kept when the start is not wanted (appending).
     */
    fun build(
        steps: List<RecordedStep>,
        id: String,
        name: String,
        nowIso: String,
        appVersion: String,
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
         * Two pages can share an element (both have a "NextButton"): waiting for it would let the
         * flow act on the page it is leaving. For a target used before, also wait for a label the
         * new page has and neither the page where that target was last used nor the one just
         * before had — or, failing that, for one of that earlier page's labels to disappear.
         */
        fun pageCheck(pkg: String, target: TargetSpec, texts: List<String>): UiPredicate? {
            val earlier = screenAtTarget.put(target.primary, texts)
            val before = previousTexts.orEmpty()
            previousTexts = texts
            // Without both screens there is nothing to compare; guessing could wait forever.
            if (earlier.isNullOrEmpty() || texts.isEmpty()) return null
            val own = (target.primary as? Locator.Node)?.text?.value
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
            ))
            waitMs = WAIT_MS
            humanCheck = null
        }

        for (step in steps) {
            when (step) {
                is RecordedStep.Start -> {
                    if (!step.open) continue
                    val url = step.url
                    if (url != null) add("OPEN_URL", obj("url" to url))
                    else add("OPEN_APP", obj("package_name" to step.packageName))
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

        return FlowJson(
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
            requirements = FlowRequirements(appVersion, listOf("github"), listOf("ui.foreground", "ui.nodes")),
            execution = FlowExecution(allowedPackages = packages.toList()),
            assets = emptyList(),
        )
    }

    /**
     * Prefers the element's ID; falls back to its exact label. An input's own text is what the
     * user typed, so it never identifies the field.
     */
    fun target(pkg: String, node: RecordedNode, editable: Boolean): TargetSpec? {
        val byId = node.resourceId?.takeIf { it.isNotBlank() }?.let { Locator.Node(pkg, resourceId = it) }
        val byText = node.text?.takeIf { !editable && it.isNotBlank() && it.length <= 200 }
            ?.let { Locator.Node(pkg, text = TextMatch(TextMatchMode.EXACT, it)) }
        val byDescription = node.contentDescription?.takeIf { it.isNotBlank() && it.length <= 200 }
            ?.let { Locator.Node(pkg, contentDescription = TextMatch(TextMatchMode.EXACT, it)) }
        val locators = listOfNotNull(byId, byText, byDescription)
        return locators.firstOrNull()?.let { TargetSpec(it, locators.drop(1)) }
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
