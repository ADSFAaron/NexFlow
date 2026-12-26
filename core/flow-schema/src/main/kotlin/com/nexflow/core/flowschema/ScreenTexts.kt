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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * The words a flow's screen steps look for, expect or type, wherever they sit: a target, the
 * targets it falls back to, the elements around it, and the conditions a step waits for.
 *
 * A recording takes them from the author's own screen, so any of them can be a Wi‑Fi name or a
 * contact. The store's check, the submission wizard, install and update all go through here, so
 * none of them can overlook a place the others know about.
 */
object ScreenTexts {

    enum class Role {
        /** Finds an element on screen. */
        LOCATOR,

        /** What an element is expected to say (`TEXT_EQUALS`). */
        EXPECTED,

        /** Typed into an input. The only one that may hold variables. */
        TYPED,
    }

    /** One place a text is written: [pointer] is a JSON pointer into the step, from `/config` or `/policy`. */
    data class Use(val action: String, val type: String, val pointer: String, val value: String, val role: Role)

    /** One text, however many places use it. */
    data class Text(
        val value: String,
        val uses: List<Use>,
        /** The flow still finds everything it needs without this text; see [without]. */
        val removable: Boolean,
        /**
         * What a row named by this text is found by instead, such as "Connected". Set when the
         * recorder kept a row's state beside its name, which it does for lists of networks and
         * devices: the name is then most likely the author's own.
         */
        val insteadOf: String? = null,
    ) {
        val likelyPersonal: Boolean get() = insteadOf != null
    }

    private val MATCH_KEYS = setOf("text", "content_description")
    private val PLACEHOLDER = Regex("""^\{\{setup\.([a-z0-9_]{1,40})\}\}$""")
    private val REFERENCE = Regex("""\{\{[^{}]*\}\}""")

    /** What a text is written as in a store flow when the installer fills it in. Always the whole text. */
    fun placeholder(setupId: String): String = "{{setup.$setupId}}"

    fun placeholderId(text: String): String? = PLACEHOLDER.matchEntire(text)?.groupValues?.get(1)

    /** Every use, in the order the steps are written. Empty for a flow with no screen steps. */
    fun uses(flow: FlowJson): List<Use> = buildList {
        flow.actions.forEach { action -> map(action) { use -> use.value.also { add(use) } } }
    }

    /** The texts an author has to decide about: each once, without what is only variables. */
    fun texts(flow: FlowJson): List<Text> =
        uses(flow).filter { REFERENCE.replace(it.value, "").isNotBlank() }.groupBy { it.value }.map { (value, uses) ->
            val removable = without(flow, setOf(value)) != null
            Text(value, uses, removable, if (removable) stateBeside(flow, value) else null)
        }

    /** [flow] with each placeholder that [answers] has a value for (by setup id) replaced by it. */
    fun fill(flow: FlowJson, answers: Map<String, String>): FlowJson =
        change(flow) { use -> placeholderId(use.value)?.let(answers::get) ?: use.value }

    /** [flow] with every use of the texts in [replacements] rewritten. */
    fun replace(flow: FlowJson, replacements: Map<String, String>): FlowJson =
        change(flow) { use -> replacements[use.value] ?: use.value }

    /** [flow] with the texts at [places] (step id, pointer) emptied; a place that is gone is skipped. */
    fun blank(flow: FlowJson, places: Set<Pair<String, String>>): FlowJson =
        if (places.isEmpty()) flow else change(flow) { use -> if (use.action to use.pointer in places) "" else use.value }

    /**
     * [flow] with every element that is found by one of [texts] found some other way: by the
     * alternatives recorded beside it. A page check that names one is dropped, as long as the step
     * still waits for its own target.
     *
     * Null when a step would be left with nothing to find its element by, or the text is typed or
     * expected rather than looked for. Never a flow that still holds one of [texts].
     */
    fun without(flow: FlowJson, texts: Set<String>): FlowJson? = runCatching {
        flow.copy(
            actions = flow.actions.map { action ->
                if (!isGuardedUiStep(action.type, action.config)) return@map action
                val config = JsonObject(
                    action.config.mapValues { (key, value) ->
                        if (key !in TARGET_KEYS || value !is JsonObject) return@mapValues value
                        val target = Json.decodeFromJsonElement(TargetSpec.serializer(), value)
                        val reduced = reduce(target, texts) ?: return null
                        if (reduced == target) value else Json.encodeToJsonElement(TargetSpec.serializer(), reduced)
                    },
                )
                val policy = action.policy?.let {
                    it.copy(
                        preconditions = reduce(action.type, it.preconditions, texts) ?: return null,
                        postconditions = reduce(action.type, it.postconditions, texts) ?: return null,
                        resumePreconditions = reduce(action.type, it.resumePreconditions, texts) ?: return null,
                    )
                }
                action.copy(config = config, policy = policy)
            },
        ).takeIf { result -> uses(result).none { it.value in texts } }
    }.getOrNull()

    /** The elements the screen steps of [action] name, outermost only. */
    fun locators(action: ActionJson): List<Locator> {
        if (!isGuardedUiStep(action.type, action.config)) return emptyList()
        val config = runCatching { V2Actions.decode(action.type, action.config, "config") }.getOrNull()
        val targets = listOfNotNull((config as? TargetActionConfig)?.target, (config as? UiScrollToConfig)?.container) +
            predicates(action).filterIsInstance<UiPredicate.ForTarget>().map { it.target }
        return targets.flatMap { listOf(it.primary) + it.alternatives } +
            listOfNotNull((config as? UiGestureConfig)?.gesture?.screenGuard)
    }

    fun predicates(action: ActionJson): List<UiPredicate> =
        action.policy?.let { it.preconditions + it.postconditions + it.resumePreconditions }.orEmpty()

    private val TARGET_KEYS = setOf("target", "container")

    private fun reduce(target: TargetSpec, texts: Set<String>): TargetSpec? {
        val all = listOf(target.primary) + target.alternatives
        val kept = all.filter { locator -> wordsOf(locator).none { it in texts } }
        return when {
            kept.size == all.size -> target
            // "The second one" counts the matches of the locator it was written for.
            kept.isEmpty() || target.occurrence != null -> null
            else -> TargetSpec(kept.first(), kept.drop(1))
        }
    }

    private fun reduce(type: String, predicates: List<UiPredicate>, texts: Set<String>): List<UiPredicate>? {
        val kept = predicates.mapNotNull { predicate ->
            reduce(predicate, texts) ?: run {
                // Only a wait has page checks to spare; anywhere else a condition is the point of the step.
                val pageCheck = predicate is UiPredicate.TargetPresent || predicate is UiPredicate.TargetAbsent
                if (type != "UI_WAIT" || !pageCheck) return null
                null
            }
        }
        return kept.takeIf { it.size == predicates.size || it.any { p -> p is UiPredicate.TargetPresent } }
    }

    private fun reduce(predicate: UiPredicate, texts: Set<String>): UiPredicate? = when (predicate) {
        is UiPredicate.TargetPresent -> reduce(predicate.target, texts)?.let { predicate.copy(target = it) }
        is UiPredicate.TargetAbsent -> reduce(predicate.target, texts)?.let { predicate.copy(target = it) }
        is UiPredicate.TargetEnabled -> reduce(predicate.target, texts)?.let { predicate.copy(target = it) }
        is UiPredicate.TextEquals -> reduce(predicate.target, texts)?.let { predicate.copy(target = it) }
        is UiPredicate.CheckedEquals -> reduce(predicate.target, texts)?.let { predicate.copy(target = it) }
        is UiPredicate.AppForeground, is UiPredicate.RegionStable, UiPredicate.ScreenUnlocked -> predicate
    }

    private fun wordsOf(locator: Locator): List<String> = when (locator) {
        is Locator.Node -> listOfNotNull(locator.text?.value, locator.contentDescription?.value) +
            listOfNotNull(locator.ancestor, locator.descendant).flatMap(::wordsOf)
        is Locator.Ocr -> listOf(locator.text.value) + locator.anchor?.let(::wordsOf).orEmpty()
        is Locator.Point -> wordsOf(locator.screenGuard)
    }

    /** The state recorded beside the row [text] names: see `RecordingFlowBuilder.target`. */
    private fun stateBeside(flow: FlowJson, text: String): String? = flow.actions.firstNotNullOfOrNull { action ->
        val target = (runCatching { V2Actions.decode(action.type, action.config, "config") }.getOrNull() as? TargetActionConfig)?.target
        if (target == null || text !in wordsOf(target.primary)) return@firstNotNullOfOrNull null
        target.alternatives.filterIsInstance<Locator.Node>()
            .firstNotNullOfOrNull { it.text?.takeIf { match -> match.mode == TextMatchMode.STARTS_WITH && match.value != text } }
            ?.value
    }

    private fun change(flow: FlowJson, to: (Use) -> String): FlowJson =
        flow.copy(actions = flow.actions.map { map(it, to) })

    /** Works on the JSON rather than the typed steps, so what a step does not change stays as it was written. */
    private fun map(action: ActionJson, to: (Use) -> String): ActionJson {
        if (!isGuardedUiStep(action.type, action.config)) return action

        fun text(value: JsonPrimitive, pointer: String, role: Role): JsonPrimitive {
            val new = to(Use(action.id, action.type, pointer, value.content, role))
            return if (new == value.content) value else JsonPrimitive(new)
        }

        fun walk(element: JsonElement, path: String): JsonElement = when (element) {
            is JsonPrimitive -> element
            is JsonArray -> JsonArray(element.mapIndexed { i, item -> walk(item, "$path/$i") })
            is JsonObject -> JsonObject(
                element.mapValues { (key, value) ->
                    val at = "$path/$key"
                    val match = (value as? JsonObject)?.get("value") as? JsonPrimitive
                    when {
                        key in MATCH_KEYS && match != null ->
                            JsonObject(value.jsonObject + ("value" to text(match, "$at/value", Role.LOCATOR)))
                        key == "value" && value is JsonPrimitive && value.isString &&
                            (element["kind"] as? JsonPrimitive)?.contentOrNull == "TEXT_EQUALS" -> text(value, at, Role.EXPECTED)
                        else -> walk(value, at)
                    }
                },
            )
        }

        val config = walk(action.config, "/config").jsonObject.let { config ->
            val typed = config["text"] as? JsonPrimitive
            if (action.type != "UI_SET_TEXT" || typed == null) config
            else JsonObject(config + ("text" to text(typed, "/config/text", Role.TYPED)))
        }
        val policy = action.policy?.let {
            val tree = Json.encodeToJsonElement(ActionPolicy.serializer(), it)
            Json.decodeFromJsonElement(ActionPolicy.serializer(), walk(tree, "/policy"))
        }
        return action.copy(config = config, policy = policy)
    }
}

/** Which apps a flow's screen steps act in, and what is special about some of them. */
object ScreenApps {

    /** Where a flow from a stranger may never act: what may be installed or allowed, and NexFlow itself. */
    private val OFF_LIMITS = setOf(
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.samsung.android.permissioncontroller", "com.miui.securitycenter",
        "com.android.packageinstaller", "com.google.android.packageinstaller",
        "com.android.vending", "com.android.systemui",
    )
    private const val NEXFLOW = "com.adsf.nexflow"
    private const val SETTINGS = "com.android.settings"

    fun isOffLimits(packageName: String): Boolean =
        packageName in OFF_LIMITS || packageName == NEXFLOW || packageName.startsWith("$NEXFLOW.")

    /** Allowed, but everything the phone can do is a few taps away there, so people are told. */
    fun isSettings(packageName: String): Boolean = packageName == SETTINGS || packageName.startsWith("$SETTINGS.")

    fun hasScreenSteps(flow: FlowJson): Boolean = flow.actions.any { isGuardedUiStep(it.type, it.config) }

    /** Every app the screen steps name, whether or not the flow declares it. */
    fun used(flow: FlowJson): Set<String> = buildSet {
        fun walk(element: JsonElement) {
            when (element) {
                is JsonPrimitive -> Unit
                is JsonArray -> element.forEach(::walk)
                is JsonObject -> element.forEach { (key, value) ->
                    if (key == "package_name" && value is JsonPrimitive) add(value.content) else walk(value)
                }
            }
        }
        flow.actions.filter { isGuardedUiStep(it.type, it.config) }.forEach { action ->
            walk(action.config)
            action.policy?.let { walk(Json.encodeToJsonElement(ActionPolicy.serializer(), it)) }
        }
    }

    /** Takes over the screen without anyone having asked for it at that moment. */
    fun startsByItself(flow: FlowJson): Boolean = hasScreenSteps(flow) && flow.triggers.any { it.type != "MANUAL" }
}
