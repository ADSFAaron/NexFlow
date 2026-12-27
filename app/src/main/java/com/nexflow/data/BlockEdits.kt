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
import com.nexflow.core.flowschema.BlockStructure
import java.util.UUID
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 * Edits that keep If, Repeat and menu blocks whole. All of them leave a flow that was already
 * broken editable: the user has to be able to repair it.
 */

/** Rows that are part of a block rather than a step of their own. */
internal val BLOCK_MARKERS: Set<ActionType> = setOf(
    ActionType.ELSE_BLOCK, ActionType.MENU_CASE,
    ActionType.END_IF, ActionType.END_REPEAT, ActionType.END_MENU,
)

private val ENDS = mapOf(
    ActionType.IF_BLOCK to ActionType.END_IF,
    ActionType.REPEAT_BLOCK to ActionType.END_REPEAT,
)

private fun Flow.ordered(): List<Action> = actions.sortedBy { it.order }

private fun List<Action>.blocks(): BlockStructure = BlockStructure.of(map { it.type.name })

private fun List<Action>.renumbered(): List<Action> = mapIndexed { i, a -> a.copy(order = i) }

/** IFs that are closed and have no ELSE yet. */
private fun List<Action>.ifsWithoutElse(blocks: BlockStructure): List<Int> = indices.filter {
    this[it].type == ActionType.IF_BLOCK && blocks.endOf(it) != null && blocks.dividersOf(it).isEmpty()
}

/**
 * Whether adding a [type] step can make sense in this flow. Markers come and go with their
 * block, so on their own they are only offered where they mend or extend one.
 */
internal fun Flow.offersStep(type: ActionType): Boolean {
    if (type !in BLOCK_MARKERS) return true
    val sorted = ordered()
    val blocks = sorted.blocks()
    fun unclosed(opener: ActionType) = sorted.indices.any { sorted[it].type == opener && blocks.endOf(it) == null }
    return when (type) {
        ActionType.ELSE_BLOCK -> sorted.ifsWithoutElse(blocks).isNotEmpty()
        ActionType.END_IF -> unclosed(ActionType.IF_BLOCK)
        ActionType.END_REPEAT -> unclosed(ActionType.REPEAT_BLOCK)
        ActionType.END_MENU -> unclosed(ActionType.SHOW_MENU)
        // Branches are added as options in the menu editor, which keeps the menu's list in step.
        else -> false
    }
}

/**
 * Adds [added] after the step [anchorId], or at the end. An If or Repeat arrives with its end,
 * and an Else goes where it can belong to one: before the end of an If that has none yet.
 */
internal fun Flow.withInserted(added: List<Action>, anchorId: String? = null): Flow {
    val sorted = ordered()
    val anchor = sorted.indexOfFirst { it.id == anchorId }
    val single = added.singleOrNull()
    val end = single?.let { ENDS[it.type] }
    val block = if (end != null) added + Action(UUID.randomUUID().toString(), end, emptyMap(), 0, true) else added
    var at = if (anchor < 0) sorted.size else anchor + 1
    if (single?.type == ActionType.ELSE_BLOCK) {
        val blocks = sorted.blocks()
        val open = sorted.ifsWithoutElse(blocks)
        // The If around the tapped row, or else the one that ends last.
        val target = open.filter { anchor >= it && anchor < blocks.endOf(it)!! }.maxOrNull()
            ?: open.maxByOrNull { blocks.endOf(it)!! }
        if (target != null) at = blocks.endOf(target)!!
    }
    return copy(actions = (sorted.take(at) + block + sorted.drop(at)).renumbered())
}

/** The rows that only mean something with the block the step at [index] opens. */
internal fun List<Action>.markersOf(index: Int): List<Action> {
    val blocks = blocks()
    return (blocks.dividersOf(index) + listOfNotNull(blocks.endOf(index))).map(::get)
}

/** False for an end or a menu branch that belongs to a block: those go when the block does. */
internal fun Flow.canDelete(id: String): Boolean {
    val sorted = ordered()
    val index = sorted.indexOfFirst { it.id == id }
    if (index < 0) return false
    val type = sorted[index].type
    // Removing an Else just joins its two halves, so it may go on its own.
    if (type !in BLOCK_MARKERS || type == ActionType.ELSE_BLOCK) return true
    return sorted.blocks().openerOf(index) == null
}

private fun Flow.blockProblems(): Set<Pair<String, BlockStructure.Kind>> {
    val sorted = ordered()
    return sorted.blocks().problems
        .filter { it.kind != BlockStructure.Kind.STEP_BEFORE_OPTION || sorted[it.index].enabled }
        .map { sorted[it.index].id to it.kind }
        .toSet()
}

/** Which menu each branch row belongs to. */
private fun Flow.branchMenus(): Map<String, String> {
    val sorted = ordered()
    val blocks = sorted.blocks()
    return sorted.indices.filter { sorted[it].type == ActionType.MENU_CASE }
        .mapNotNull { i -> blocks.openerOf(i)?.let { sorted[i].id to sorted[it].id } }
        .toMap()
}

/**
 * Whether [after] broke something about the blocks that was whole in this flow. A branch moved
 * into another menu counts: that menu does not list it, so its steps would never run.
 */
internal fun Flow.breaksBlocks(after: Flow): Boolean {
    val menus = after.branchMenus()
    return branchMenus().any { (case, menu) -> menus[case] != menu } ||
        (after.blockProblems() - blockProblems()).isNotEmpty()
}

/** Whether [step] is a menu branch taking a name another branch of its menu already has. */
internal fun Flow.duplicatesOption(step: Action): Boolean {
    if (step.type != ActionType.MENU_CASE) return false
    val sorted = ordered()
    val blocks = sorted.blocks()
    val menu = blocks.openerOf(sorted.indexOfFirst { it.id == step.id }) ?: return false
    return blocks.dividersOf(menu).map(sorted::get)
        .any { it.id != step.id && it.config["option"] == step.config["option"] }
}

/**
 * Replaces one step with [step]. A menu branch is picked by its text, so renaming one from its
 * row renames the option in the menu too.
 */
internal fun Flow.withStep(step: Action): Flow {
    val sorted = ordered()
    val index = sorted.indexOfFirst { it.id == step.id }
    val replaced = copy(actions = actions.map { if (it.id == step.id) step else it })
    if (index < 0 || step.type != ActionType.MENU_CASE) return replaced
    val menu = sorted.blocks().openerOf(index)?.let(sorted::get) ?: return replaced
    val options = menu.menuOptions().toMutableList()
    val at = options.indexOf(sorted[index].config["option"])
    if (at < 0) return replaced
    options[at] = step.config["option"].orEmpty()
    val renamed = menu.withTextFields(
        mapOf("title" to menu.config["title"].orEmpty(), "options" to Json.encodeToString(options)),
    )
    return replaced.copy(actions = replaced.actions.map { if (it.id == menu.id) renamed else it })
}
