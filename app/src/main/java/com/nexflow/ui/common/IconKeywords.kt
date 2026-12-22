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

/**
 * What a person types to find an icon in their own language, as a table from the English word in
 * an icon's name (the `car` of `directions_car`) to the words they would say for it.
 *
 * The catalog's 2132 icons are named in English and nothing else, so "車" found nothing. The
 * table is one array resource per language (`icon_keywords`); each item is
 * `word|term,term,…`, e.g. `car|車,汽車,轎車`. It covers the common concepts, not all of
 * the catalog: an icon with no entry is still found by its English name.
 *
 * A query finds every word that has a term it is part of — "車" is part of 汽車, 公車, 火車,
 * 腳踏車 and so finds the car, bus, train and bike icons. The icons are then those whose name has
 * that word as a whole piece: by keyword, `car` finds `directions_car` and `car_rental` but not
 * `credit_card`, whose pieces are `credit` and `card`. (Typing the English "car" is the ordinary
 * substring search, which does find `credit_card`; that is how it has always worked.)
 */
class IconKeywords private constructor(private val entries: List<Entry>) {

    private class Entry(val word: String, val term: String)

    /** The icon-name words [query] stands for in this language; empty when it is not part of any term. */
    fun wordsFor(query: String): Set<String> {
        val needle = SearchMatch.normalize(query)
        if (needle.isEmpty()) return emptySet()
        return entries.filter { needle in it.term }.mapTo(HashSet()) { it.word }
    }

    companion object {
        val EMPTY = IconKeywords(emptyList())

        /** Parses `word|term,term` items. A malformed item is skipped rather than failing the picker. */
        fun parse(items: List<String>): IconKeywords = IconKeywords(
            items.flatMap { item ->
                val word = wordOf(item) ?: return@flatMap emptyList()
                item.substringAfter('|').split(',')
                    .map { SearchMatch.normalize(it) }
                    .filter { it.isNotEmpty() }
                    .map { Entry(word, it) }
            },
        )

        /** The icon-name word on the left of an item, or null for an item that is not `word|terms`. */
        fun wordOf(item: String): String? =
            item.substringBefore('|', missingDelimiterValue = "").trim().lowercase()
                .takeIf { it.isNotEmpty() && '|' in item }
    }
}
