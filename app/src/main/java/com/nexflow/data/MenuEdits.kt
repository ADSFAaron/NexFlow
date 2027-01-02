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
package com.nexflow.data

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * One row of the menu editor.
 *
 * @param origin the row this one was when the editor opened, or null for a row added since. It is
 *   what carries a branch's steps along when rows above it are removed.
 */
data class MenuOption(val text: String, val origin: Int?)

/** The options a SHOW_MENU step lists, in order; empty when it has none that can be read. */
internal fun Action.menuOptions(): List<String> =
    runCatching { Json.decodeFromString<List<String>>(config["options"] ?: "[]") }.getOrDefault(emptyList())

/**
 * Applies the menu editor to the SHOW_MENU step [showMenuId] and the MENU_CASE markers under it.
 * A kept option keeps its branch, a new one starts empty, and a removed one goes with its steps.
 */
internal fun Flow.withMenu(showMenuId: String, title: String, options: List<MenuOption>): Flow {
    val sorted = actions.sortedBy { it.order }
    val showMenuIdx = sorted.indexOfFirst { it.id == showMenuId }
    if (showMenuIdx == -1) return this

    var depth = 0
    var endMenuIdx = -1
    val caseStartIndices = mutableListOf<Int>()
    for (k in showMenuIdx until sorted.size) {
        when (sorted[k].type) {
            ActionType.SHOW_MENU -> depth++
            ActionType.END_MENU -> if (--depth == 0) { endMenuIdx = k; break }
            // Only this menu's own cases; a nested menu's sit one level down.
            ActionType.MENU_CASE -> if (depth == 1) caseStartIndices.add(k)
            else -> {}
        }
    }
    if (endMenuIdx == -1) return this

    // Each branch is its marker and everything up to the next one.
    val branches = caseStartIndices.mapIndexed { i, start ->
        sorted.subList(start, caseStartIndices.getOrNull(i + 1) ?: endMenuIdx)
    }

    // A run picks a branch by its text, so that is what says which branch a row owns. Position
    // only breaks the tie for a row whose text matches no marker.
    val oldTexts = sorted[showMenuIdx].menuOptions()
    val unclaimed = branches.indices.toMutableList()
    val owned = HashMap<Int, Int>()
    options.mapNotNull { it.origin }.sorted().forEach { origin ->
        val byText = unclaimed.firstOrNull { branches[it].first().config["option"] == oldTexts.getOrNull(origin) }
        val branch = byText ?: origin.takeIf { it in unclaimed && it >= 0 } ?: return@forEach
        owned[origin] = branch
        unclaimed.remove(branch)
    }
    // Branches no row ever pointed at were not shown in the editor, so saving must not delete them.
    val unseen = unclaimed.filter { branches[it].first().config["option"] !in oldTexts && it >= oldTexts.size }

    val block = mutableListOf<Action>()
    options.forEach { option ->
        val branch = option.origin?.let(owned::get)?.let(branches::get)
        if (branch == null) {
            block += Action(UUID.randomUUID().toString(), ActionType.MENU_CASE, mapOf("option" to option.text), 0, true)
        } else {
            block += branch.first().withTextFields(mapOf("option" to option.text))
            block += branch.drop(1)
        }
    }
    unseen.forEach { block += branches[it] }

    val menu = sorted[showMenuIdx].withTextFields(
        mapOf("title" to title, "options" to Json.encodeToString(options.map { it.text })),
    )
    val all = sorted.subList(0, showMenuIdx) + menu + block + sorted.subList(endMenuIdx, sorted.size)
    return copy(actions = all.mapIndexed { i, a -> a.copy(order = i) })
}
