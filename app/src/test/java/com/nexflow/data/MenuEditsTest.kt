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
import com.nexflow.core.automation.model.ActionType.END_MENU
import com.nexflow.core.automation.model.ActionType.MENU_CASE
import com.nexflow.core.automation.model.ActionType.SHOW_MENU
import com.nexflow.core.automation.model.ActionType.TOAST
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.testing.testMetadata
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Saving the menu editor must not move or lose the steps inside the branches. */
class MenuEditsTest {

    private fun step(id: String, type: ActionType, config: Map<String, String> = emptyMap()) =
        Action(id, type, config, 0, true)

    private fun toast(id: String) = step(id, TOAST, mapOf("message" to id))
    private fun menu(id: String) = step(id, SHOW_MENU, mapOf("title" to id, "options" to "[\"A\",\"B\",\"C\"]"))
    private fun case(option: String) = step("case-$option", MENU_CASE, mapOf("option" to option))

    private fun flowOf(vararg steps: Action) = Flow(
        id = "f", schemaVersion = 2, name = "F", description = "", author = null,
        icon = null, iconColor = null, tags = emptyList(), enabled = false,
        createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(), actions = steps.mapIndexed { i, a -> a.copy(order = i) },
        variables = emptyList(), metadata = testMetadata,
    )

    private val flow = flowOf(
        menu("m"),
        case("A"), toast("a1"), toast("a2"),
        case("B"), toast("b1"),
        case("C"), toast("c1"),
        step("end", END_MENU),
        toast("after"),
    )

    private fun kept(vararg options: Pair<String, Int?>) = options.map { MenuOption(it.first, it.second) }

    /** Each step as the editor lists it: a case by its option, anything else by its id. */
    private fun Flow.shape() = actions.sortedBy { it.order }
        .map { if (it.type == MENU_CASE) "[${it.config["option"]}]" else it.id }

    @Test
    fun `saving without a change keeps every step where it was`() {
        val saved = flow.withMenu("m", "m", kept("A" to 0, "B" to 1, "C" to 2))

        assertEquals(flow.shape(), saved.shape())
        assertEquals(List(10) { it }, saved.actions.map { it.order })
    }

    @Test
    fun `renaming an option keeps its steps`() {
        val saved = flow.withMenu("m", "title", kept("A" to 0, "Bee" to 1, "C" to 2))

        assertEquals(listOf("m", "[A]", "a1", "a2", "[Bee]", "b1", "[C]", "c1", "end", "after"), saved.shape())
        assertEquals("title", saved.actions.first().config["title"])
    }

    @Test
    fun `removing a middle option removes its steps and leaves the others with theirs`() {
        val saved = flow.withMenu("m", "m", kept("A" to 0, "C" to 2))

        assertEquals(listOf("m", "[A]", "a1", "a2", "[C]", "c1", "end", "after"), saved.shape())
    }

    @Test
    fun `an added option starts empty`() {
        val saved = flow.withMenu("m", "m", kept("A" to 0, "B" to 1, "C" to 2, "D" to null))

        assertEquals(
            listOf("m", "[A]", "a1", "a2", "[B]", "b1", "[C]", "c1", "[D]", "end", "after"),
            saved.shape(),
        )
    }

    @Test
    fun `a menu that was just added can be edited while its branches are empty`() {
        val empty = flowOf(menu("m"), case("A"), case("B"), step("end", END_MENU))

        val saved = empty.withMenu("m", "title", kept("A" to 0, "B" to 1))

        assertEquals(listOf("m", "[A]", "[B]", "end"), saved.shape())
        assertEquals("title", saved.actions.first().config["title"])
    }

    @Test
    fun `a menu inside a branch is carried along whole`() {
        val nested = flowOf(
            menu("m"),
            case("A"), menu("inner"), case("x"), toast("x1"), step("inner-end", END_MENU),
            case("B"), toast("b1"),
            step("end", END_MENU),
        )

        val saved = nested.withMenu("m", "m", kept("A" to 0, "B" to 1))

        assertEquals(nested.shape(), saved.shape())
    }

    @Test
    fun `cases stored in another order than the options still follow their text`() {
        val shuffled = flowOf(
            step("m", SHOW_MENU, mapOf("title" to "m", "options" to "[\"A\",\"B\"]")),
            case("B"), toast("b1"), case("A"), toast("a1"), step("end", END_MENU),
        )

        val saved = shuffled.withMenu("m", "m", kept("A" to 0, "B" to 1))

        assertEquals(listOf("m", "[A]", "a1", "[B]", "b1", "end"), saved.shape())
    }

    @Test
    fun `a branch no option points at is kept rather than deleted unseen`() {
        val extra = flowOf(
            step("m", SHOW_MENU, mapOf("title" to "m", "options" to "[\"A\",\"B\"]")),
            case("A"), case("B"), case("Z"), toast("z1"), step("end", END_MENU),
        )

        val saved = extra.withMenu("m", "m", kept("A" to 0, "B" to 1))

        assertEquals(listOf("m", "[A]", "[B]", "[Z]", "z1", "end"), saved.shape())
    }
}
