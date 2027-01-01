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

/**
 * How the block markers in a flat action list pair up: the one reading of it, for the
 * validator, the interpreter and the editor.
 *
 * Works on action type names in execution order. An end marker closes only the block opened
 * last, so crossed blocks leave the outer one unclosed.
 */
class BlockStructure private constructor(
    /** For each ELSE, MENU_CASE and end marker that belongs to a block: that block's opener. */
    private val openers: Map<Int, Int>,
    /** For each closed block: opener index to end marker index. */
    private val ends: Map<Int, Int>,
    private val dividers: Map<Int, List<Int>>,
    val problems: List<Problem>,
) {
    enum class Kind {
        /** An IF, REPEAT or menu with no end marker of its own. */
        UNCLOSED,

        /** An ELSE, MENU_CASE or end marker that no block claims. */
        UNOPENED,

        /** A step between a menu and its first option, which no choice would ever run. */
        STEP_BEFORE_OPTION,
    }

    data class Problem(val index: Int, val kind: Kind)

    /** The end marker of the block opened at [index], or null when it has none. */
    fun endOf(index: Int): Int? = ends[index]

    /** The ELSE or MENU_CASE rows of the block opened at [index], in order. */
    fun dividersOf(index: Int): List<Int> = dividers[index].orEmpty()

    /** The opener of the block the marker at [index] belongs to, or null. */
    fun openerOf(index: Int): Int? = openers[index]

    companion object {
        private val OPENERS = setOf("IF_BLOCK", "REPEAT_BLOCK", "SHOW_MENU")
        private val ENDS = mapOf("END_IF" to "IF_BLOCK", "END_REPEAT" to "REPEAT_BLOCK", "END_MENU" to "SHOW_MENU")

        fun of(types: List<String>): BlockStructure {
            val openers = mutableMapOf<Int, Int>()
            val ends = mutableMapOf<Int, Int>()
            val dividers = mutableMapOf<Int, MutableList<Int>>()
            val problems = mutableListOf<Problem>()
            val stack = ArrayDeque<Int>()

            /** Makes the marker at [index] part of the innermost block if that is a [opener]. */
            fun claim(index: Int, opener: String): Int? {
                val open = stack.lastOrNull()?.takeIf { types[it] == opener }
                if (open == null) problems += Problem(index, Kind.UNOPENED) else openers[index] = open
                return open
            }

            types.forEachIndexed { index, type ->
                val menu = stack.lastOrNull()?.takeIf { types[it] == "SHOW_MENU" && it !in dividers }
                if (menu != null && type != "MENU_CASE" && type !in ENDS) {
                    problems += Problem(index, Kind.STEP_BEFORE_OPTION)
                }
                when (type) {
                    in OPENERS -> stack.addLast(index)
                    "ELSE_BLOCK" -> {
                        val open = stack.lastOrNull()?.takeIf { types[it] == "IF_BLOCK" && it !in dividers }
                        if (open == null) {
                            problems += Problem(index, Kind.UNOPENED)
                        } else {
                            openers[index] = open
                            dividers[open] = mutableListOf(index)
                        }
                    }
                    "MENU_CASE" -> claim(index, "SHOW_MENU")?.let { dividers.getOrPut(it) { mutableListOf() } += index }
                    in ENDS -> claim(index, ENDS.getValue(type))?.let {
                        ends[it] = index
                        stack.removeLast()
                    }
                }
            }
            stack.forEach { problems += Problem(it, Kind.UNCLOSED) }
            return BlockStructure(openers, ends, dividers, problems)
        }
    }
}
