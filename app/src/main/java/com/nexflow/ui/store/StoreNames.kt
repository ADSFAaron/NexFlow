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

import com.nexflow.store.tools.StoreValidator
import java.text.Normalizer
import java.util.Locale

/**
 * How what an author types becomes the store name and tags, which the store holds to
 * [StoreValidator.SLUG] and [StoreValidator.TAG]: ASCII lowercase letters, digits and hyphens only.
 *
 * Nobody types that on the first try, so the field keeps what was typed and this is what is
 * submitted, shown under the field. The same ways of writing the same thing all come out alike:
 * full-width letters and punctuation (`ＷｉＦｉ`, `，`), capitals, spaces of any width, underscores.
 * What cannot be made valid (Chinese, symbols) is not dropped: it is named, so the author fixes it
 * rather than finding the store refusing something they never saw.
 */
object StoreNames {
    const val MAX_TAGS = 10

    /** NFKC folds full-width letters, digits, hyphens, commas and spaces to their ordinary forms. */
    private fun fold(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKC)

    private val SEPARATOR_RUNS = Regex("[\\s_]+")
    private val HYPHEN_RUNS = Regex("-{2,}")

    /** One name: folded, lowercased, spaces and underscores to hyphens, no doubled or edge hyphens. */
    private fun tidy(text: String): String = fold(text).lowercase(Locale.ROOT)
        .replace(SEPARATOR_RUNS, "-")
        .replace(HYPHEN_RUNS, "-")
        .trim('-')

    /** The store name [raw] stands for. May still be invalid: see [slugProblem]. */
    fun slug(raw: String): String = tidy(raw)

    enum class SlugProblem { TOO_SHORT, TOO_LONG, BAD_CHARS }

    /** Why [slug]'s result would be refused, or null when it is fine. */
    fun slugProblem(raw: String): SlugProblem? {
        val slug = slug(raw)
        return when {
            // Checked first: "快速付款" is not "too short", it is the wrong kind of character.
            slug.any { it !in 'a'..'z' && it !in '0'..'9' && it != '-' } -> SlugProblem.BAD_CHARS
            !StoreValidator.SLUG.matches(slug) -> if (slug.length < 3) SlugProblem.TOO_SHORT else SlugProblem.TOO_LONG
            else -> null
        }
    }

    /**
     * @property valid what will be submitted, in the order written, without repeats.
     * @property invalid what was written but cannot be a tag, as the author wrote it.
     */
    data class Tags(val valid: List<String>, val invalid: List<String>) {
        val tooMany: Boolean get() = valid.size > MAX_TAGS
        val ok: Boolean get() = invalid.isEmpty() && !tooMany
    }

    // Folding already turns "，" and "；" into "," and ";"; "、" is the one comma it leaves alone.
    private val TAG_SEPARATORS = Regex("[,;\\r\\n、]")

    /**
     * Tags from free text. Commas of any width, `;`, `、` and line breaks separate tags; a space
     * *inside* one becomes a hyphen ("night mode" is one tag, "night-mode"); a leading `#` is
     * dropped, as people write them that way.
     */
    fun tags(raw: String): Tags {
        val valid = LinkedHashSet<String>()
        val invalid = LinkedHashSet<String>()
        fold(raw).split(TAG_SEPARATORS).forEach { part ->
            val written = part.trim()
            if (written.isEmpty()) return@forEach
            val tag = tidy(written.trimStart('#'))
            when {
                tag.isEmpty() -> Unit // only "#", or only hyphens: nothing was meant
                StoreValidator.TAG.matches(tag) -> valid += tag
                else -> invalid += written
            }
        }
        return Tags(valid.toList(), invalid.toList())
    }
}
