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
import com.nexflow.core.automation.model.TriggerLogic
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BlockEditsTest {

    /** One step per word; a word that is no type is a toast, and its id is the word itself. */
    private fun flow(vararg words: String) = Flow(
        id = "f", schemaVersion = 2, name = "n", description = "", author = null, tags = emptyList(),
        enabled = false, createdAt = 0, updatedAt = 0, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(), variables = emptyList(),
        actions = words.mapIndexed { i, word -> step(word, i) },
    )

    private fun step(word: String, order: Int = 0, config: Map<String, String> = emptyMap()): Action {
        val type = ActionType.entries.find { it.name == word.substringBefore('#') }
        return Action(word, type ?: ActionType.TOAST, config, order, true)
    }

    /** The step list back as words; rows added by an edit show their type. */
    private fun Flow.words(): List<String> = actions.sortedBy { it.order }.map {
        if (it.type == ActionType.TOAST || it.id.startsWith(it.type.name)) it.id else it.type.name
    }

    @Test
    fun `an if or repeat arrives with its end`() {
        assertEquals(
            listOf("a", "IF_BLOCK", "END_IF"),
            flow("a").withInserted(listOf(step("IF_BLOCK"))).words(),
        )
        assertEquals(
            listOf("REPEAT_BLOCK", "END_REPEAT", "a"),
            flow("x", "a").withInserted(listOf(step("REPEAT_BLOCK")), "x").words().drop(1),
        )
    }

    @Test
    fun `an else added at the end goes inside the if that lacks one`() {
        val before = flow("IF_BLOCK", "a", "END_IF", "b")
        assertEquals(
            listOf("IF_BLOCK", "a", "ELSE_BLOCK", "END_IF", "b"),
            before.withInserted(listOf(step("ELSE_BLOCK"))).words(),
        )
    }

    @Test
    fun `an else added from an if goes to that if, after its steps`() {
        val before = flow("IF_BLOCK#1", "a", "END_IF#1", "IF_BLOCK#2", "b", "END_IF#2")
        assertEquals(
            listOf("IF_BLOCK#1", "a", "ELSE_BLOCK", "END_IF#1", "IF_BLOCK#2", "b", "END_IF#2"),
            before.withInserted(listOf(step("ELSE_BLOCK")), "IF_BLOCK#1").words(),
        )
    }

    @Test
    fun `markers are only offered where they fit`() {
        assertFalse(flow("a").offersStep(ActionType.ELSE_BLOCK))
        assertFalse(flow("IF_BLOCK", "ELSE_BLOCK", "END_IF").offersStep(ActionType.ELSE_BLOCK))
        assertFalse(flow("IF_BLOCK", "END_IF").offersStep(ActionType.END_IF))
        assertTrue(flow("IF_BLOCK", "a").offersStep(ActionType.END_IF))
        assertFalse(flow("SHOW_MENU", "MENU_CASE", "END_MENU").offersStep(ActionType.MENU_CASE))
        assertTrue(flow("a").offersStep(ActionType.IF_BLOCK))
    }

    @Test
    fun `deleting what opens a block takes its markers and keeps the steps`() {
        val before = flow("IF_BLOCK", "a", "ELSE_BLOCK", "b", "END_IF", "c")
        val removed = before.stepWithGuard("IF_BLOCK")
        val after = before.withoutStep("IF_BLOCK")
        assertEquals(listOf("a", "b", "c"), after.words())
        assertEquals(before.words(), after.withSteps(removed).words())
    }

    @Test
    fun `deleting a menu keeps every branch's steps and can be undone`() {
        val before = flow("SHOW_MENU", "MENU_CASE#1", "a", "MENU_CASE#2", "b", "END_MENU")
        val removed = before.stepWithGuard("SHOW_MENU")
        val after = before.withoutStep("SHOW_MENU")
        assertEquals(listOf("a", "b"), after.words())
        assertEquals(before.words(), after.withSteps(removed).words())
    }

    @Test
    fun `an end goes alone only when nothing opens it`() {
        val whole = flow("IF_BLOCK", "ELSE_BLOCK", "END_IF", "SHOW_MENU", "MENU_CASE", "END_MENU")
        assertFalse(whole.canDelete("END_IF"))
        assertFalse(whole.canDelete("MENU_CASE"))
        assertFalse(whole.canDelete("END_MENU"))
        assertTrue(whole.canDelete("ELSE_BLOCK"))
        assertTrue(flow("a", "END_IF").canDelete("END_IF"))
    }

    @Test
    fun `a move that pulls a block apart is noticed, one that only moves steps is not`() {
        val before = flow("a", "IF_BLOCK", "b", "END_IF")
        assertTrue(before.breaksBlocks(flow("a", "END_IF", "IF_BLOCK", "b")))
        assertFalse(before.breaksBlocks(flow("IF_BLOCK", "a", "b", "END_IF")))
        val menu = flow("a", "SHOW_MENU", "MENU_CASE", "END_MENU")
        assertTrue(menu.breaksBlocks(flow("SHOW_MENU", "a", "MENU_CASE", "END_MENU")))
    }

    @Test
    fun `a branch may not take another's name`() {
        val menu = step("SHOW_MENU", 0, mapOf("title" to "Pick", "options" to """["one","two"]"""))
        val first = step("MENU_CASE#1", 1, mapOf("option" to "one"))
        val second = step("MENU_CASE#2", 2, mapOf("option" to "two"))
        val before = flow().copy(actions = listOf(menu, first, second, step("END_MENU", 3)))

        assertTrue(before.duplicatesOption(second.withTextFields(mapOf("option" to "one"))))
        assertFalse(before.duplicatesOption(second.withTextFields(mapOf("option" to "two"))))
        assertFalse(before.duplicatesOption(second.withTextFields(mapOf("option" to "three"))))
    }

    @Test
    fun `a branch row stays with its menu`() {
        val before = flow(
            "SHOW_MENU#1", "MENU_CASE#1", "a", "MENU_CASE#2", "END_MENU#1", "SHOW_MENU#2", "MENU_CASE#3", "END_MENU#2",
        )
        // The first menu would list an option it no longer has, and the second would never offer it.
        val moved = flow(
            "SHOW_MENU#1", "MENU_CASE#1", "a", "END_MENU#1", "SHOW_MENU#2", "MENU_CASE#3", "MENU_CASE#2", "END_MENU#2",
        )
        assertTrue(before.breaksBlocks(moved))
        val swapped = flow(
            "SHOW_MENU#1", "MENU_CASE#2", "MENU_CASE#1", "a", "END_MENU#1", "SHOW_MENU#2", "MENU_CASE#3", "END_MENU#2",
        )
        assertFalse(before.breaksBlocks(swapped))
    }

    @Test
    fun `an already broken flow can still be rearranged and mended`() {
        val broken = flow("IF_BLOCK", "a", "b")
        assertFalse(broken.breaksBlocks(flow("IF_BLOCK", "b", "a")))
        assertFalse(broken.breaksBlocks(flow("IF_BLOCK", "a", "b", "END_IF")))
    }

    @Test
    fun `renaming a branch row renames the menu's option`() {
        val menu = step("SHOW_MENU", 0, mapOf("title" to "Pick", "options" to """["one","two"]"""))
        val first = step("MENU_CASE#1", 1, mapOf("option" to "one"))
        val second = step("MENU_CASE#2", 2, mapOf("option" to "two"))
        val before = flow().copy(actions = listOf(menu, first, second, step("END_MENU", 3)))

        val after = before.withStep(second.withTextFields(mapOf("option" to "zwei")))

        assertEquals(listOf("one", "zwei"), after.actions.first().menuOptions())
        assertEquals("Pick", after.actions.first().config["title"])
    }
}
