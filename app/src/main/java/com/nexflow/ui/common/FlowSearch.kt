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
package com.nexflow.ui.common

import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConfiguredStep
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.executor.NotificationActionExecutor

/** From this many flows on, a list of them is longer than a screen and gets a search box. */
const val SEARCH_MIN_FLOWS = 6

/** How many of a flow's triggers its card names. */
const val CARD_TRIGGERS = 2

/** Steps that only close or split a block: every flow with an If has one, so none is found by it. */
val STRUCTURAL_ACTIONS = setOf(
    ActionType.ELSE_BLOCK,
    ActionType.END_IF,
    ActionType.END_REPEAT,
    ActionType.MENU_CASE,
    ActionType.END_MENU,
)

/**
 * One flow and the words it can be found by, in the language on screen. Built once per change of
 * the flow list, not once per keystroke.
 */
class FlowSearchEntry(
    val flow: Flow,
    /** Name of each trigger's type, in the flow's order. */
    val triggers: List<Pair<TriggerType, String>>,
    /** Names of the conditions' and actions' types. */
    val steps: List<String>,
    /** Names of the apps the flow refers to. */
    val apps: List<String>,
)

/**
 * A flow that passed the filter.
 *
 * @param reason what matched the search but cannot be seen on the flow's card, or null when the
 *   card already shows why the flow is there.
 */
data class FlowMatch(val flow: Flow, val reason: String? = null)

/** Searching and filtering the user's flows. Which text matches is [SearchMatch]'s rule. */
object FlowSearch {

    /** `component=pkg/.Class` or `package=pkg` inside an `Intent.toUri` string. */
    private val INTENT_PACKAGE = Regex(";(?:component|package)=([^;/]+)")

    private val WHITESPACE = Regex("\\s+")

    /**
     * The apps [flow] refers to. Only the settings that name an app are read: phone numbers,
     * addresses and message texts are never searched.
     */
    fun packagesOf(flow: Flow): Set<String> {
        val steps: List<ConfiguredStep> = flow.triggers + flow.conditions + flow.actions
        val found = mutableSetOf<String>()
        for (step in steps) {
            val config = step.config
            config["package_name"]?.let(found::add)
            config["intent_uri"]?.let { uri -> intentPackage(uri)?.let(found::add) }
            // The editor keeps what was picked for the other choices, so only the chosen one counts.
            when (config["tap_action"]) {
                NotificationActionExecutor.TAP_OPEN_APP -> config["tap_package"]?.let(found::add)
                NotificationActionExecutor.TAP_OPEN_SHORTCUT ->
                    (config["tap_shortcut_package"]?.takeIf { it.isNotBlank() }
                        ?: config["tap_shortcut_uri"]?.let(::intentPackage))
                        ?.let(found::add)
            }
        }
        // A recorded flow names its apps here rather than in any one step.
        flow.metadata?.execution?.allowedPackages?.let(found::addAll)
        return found.filterTo(mutableSetOf()) { it.isNotBlank() }
    }

    private fun intentPackage(uri: String): String? = INTENT_PACKAGE.find(uri)?.groupValues?.get(1)

    /**
     * The flows that are [type]-triggered (any, when null) and match [query]. With a query, flows
     * found by name come first, then by description or trigger, then by anything else, so that
     * searching "notification" is not buried under every flow that happens to post one. Within a
     * group the order of [entries] is kept.
     */
    fun filter(entries: List<FlowSearchEntry>, query: String, type: TriggerType?): List<FlowMatch> {
        val ofType = entries.filter { entry -> type == null || entry.flow.triggers.any { it.type == type } }
        if (query.isBlank()) return ofType.map { FlowMatch(it.flow) }
        return ofType
            .mapNotNull { entry -> rank(entry, query)?.let { it to entry } }
            .sortedBy { it.first }
            .map { (_, entry) -> FlowMatch(entry.flow, reason(entry, query, type)) }
    }

    private fun rank(entry: FlowSearchEntry, query: String): Int? {
        val name = entry.flow.name
        val prominent = listOf(name, entry.flow.description) + entry.triggers.map { it.second }
        val everything = prominent + entry.steps + entry.apps
        return when {
            SearchMatch.matches(query, name) -> 0
            SearchMatch.matches(query, *prominent.toTypedArray()) -> 1
            SearchMatch.matches(query, *everything.toTypedArray()) -> 2
            else -> null
        }
    }

    private fun reason(entry: FlowSearchEntry, query: String, type: TriggerType?): String? {
        val ordered = entry.triggers.sortedByDescending { it.first == type }
        val onCard = listOf(entry.flow.name, entry.flow.description) + ordered.take(CARD_TRIGGERS).map { it.second }
        val unexplained = query.trim().split(WHITESPACE)
            .filterNot { SearchMatch.matches(it, *onCard.toTypedArray()) }
        if (unexplained.isEmpty()) return null
        return (ordered.drop(CARD_TRIGGERS).map { it.second } + entry.steps + entry.apps)
            .distinct()
            .filter { label -> unexplained.any { SearchMatch.matches(it, label) } }
            .take(REASON_LABELS)
            .joinToString(" · ")
            .takeIf { it.isNotEmpty() }
    }

    private const val REASON_LABELS = 3

    /** The triggers a card names, the one being filtered by first. */
    fun cardTriggers(triggers: List<Trigger>, first: TriggerType?): List<Trigger> =
        triggers.sortedByDescending { it.type == first }.take(CARD_TRIGGERS)

    /**
     * The trigger types worth a chip: those that would narrow the list, most used first. Manual
     * goes last because a new flow starts with it. The [selected] type stays even when no flow
     * has it any more, so that it can still be unselected.
     */
    fun triggerChips(flows: List<Flow>, selected: TriggerType?): List<TriggerType> {
        val counts = flows.flatMap { flow -> flow.triggers.map { it.type }.distinct() }
            .groupingBy { it }
            .eachCount()
        val useful = if (counts.size < 2) emptyList() else counts.filterValues { it < flows.size }.keys.toList()
        return (useful + listOfNotNull(selected)).distinct().sortedWith(
            compareBy<TriggerType> { it == TriggerType.MANUAL }
                .thenByDescending { counts[it] ?: 0 }
                .thenBy { it.ordinal },
        )
    }
}
