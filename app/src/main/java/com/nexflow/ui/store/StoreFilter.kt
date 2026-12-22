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
package com.nexflow.ui.store

import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.data.store.StoreListing
import com.nexflow.ui.common.SearchMatch
import java.util.Locale

/** What the store list shows: the featured row, and everything else that matches. */
data class StoreSections(val featured: List<StoreItem>, val others: List<StoreItem>) {
    val isEmpty: Boolean get() = featured.isEmpty() && others.isEmpty()
}

object StoreFilter {
    /**
     * Featured flows get their own section only while the user is just browsing; a search or a
     * tag gives one flat list, featured flows first.
     *
     * The query matches the title and description in the language shown, the tags and the slug,
     * by [SearchMatch]'s rule (the one every search box in the app uses): case, spacing and
     * hyphens do not matter, and every word of it has to match somewhere.
     */
    fun sections(state: StoreUiState, query: String, tag: String?, locale: Locale): StoreSections {
        val index = StoreIndex(generatedAt = "", flows = state.items.map { it.entry }, featured = state.featured)
        val bySlug = state.items.associateBy { it.entry.slug }
        val ordered = StoreListing.ordered(index, locale).map { bySlug.getValue(it.slug) }
        val matching = ordered.filter { item ->
            (tag == null || tag in item.entry.tags) && matches(item, query, locale)
        }
        if (query.isNotBlank() || tag != null) return StoreSections(emptyList(), matching)
        val featured = state.featured.toSet()
        return StoreSections(
            featured = matching.filter { it.entry.slug in featured },
            others = matching.filterNot { it.entry.slug in featured },
        )
    }

    private fun matches(item: StoreItem, query: String, locale: Locale): Boolean {
        val text = StoreListing.text(item.entry.languages, locale)?.text
        return SearchMatch.matches(
            query,
            text?.title,
            text?.description,
            item.entry.slug,
            *item.entry.tags.toTypedArray(),
        )
    }
}
