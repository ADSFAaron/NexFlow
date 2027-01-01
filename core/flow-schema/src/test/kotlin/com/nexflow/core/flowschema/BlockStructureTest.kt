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

import com.nexflow.core.flowschema.BlockStructure.Kind
import com.nexflow.core.flowschema.BlockStructure.Problem
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class BlockStructureTest {

    private fun read(vararg types: String) = BlockStructure.of(types.toList())

    @Test
    fun `whole blocks pair up, nested ones included`() {
        val blocks = read(
            "IF_BLOCK", "REPEAT_BLOCK", "END_REPEAT", "ELSE_BLOCK", "END_IF",
            "SHOW_MENU", "MENU_CASE", "TOAST", "MENU_CASE", "END_MENU",
        )
        assertEquals(emptyList<Problem>(), blocks.problems)
        assertEquals(4, blocks.endOf(0))
        assertEquals(2, blocks.endOf(1))
        assertEquals(listOf(3), blocks.dividersOf(0))
        assertEquals(9, blocks.endOf(5))
        assertEquals(listOf(6, 8), blocks.dividersOf(5))
        assertEquals(5, blocks.openerOf(8))
    }

    @Test
    fun `an end closes only the block opened last`() {
        val blocks = read("IF_BLOCK", "REPEAT_BLOCK", "END_IF", "END_REPEAT")
        assertNull(blocks.endOf(0))
        assertEquals(3, blocks.endOf(1))
        assertEquals(listOf(Problem(2, Kind.UNOPENED), Problem(0, Kind.UNCLOSED)), blocks.problems)
    }

    @Test
    fun `steps before the first option are called out, but not what is inside them`() {
        val blocks = read("SHOW_MENU", "IF_BLOCK", "TOAST", "END_IF", "MENU_CASE", "END_MENU")
        assertEquals(listOf(Problem(1, Kind.STEP_BEFORE_OPTION)), blocks.problems)
    }
}
