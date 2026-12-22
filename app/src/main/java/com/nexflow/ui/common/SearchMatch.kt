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

import java.text.Normalizer
import java.util.Locale

/**
 * The one rule every search box in the app filters by, so "wifi" finds "Wi‑Fi" and a full-width
 * "ＮＦＣ" finds "NFC" whichever list it is typed into.
 *
 * Text is compared as its letters and digits only: Unicode-compatibility normalised (full-width to
 * half-width and the like), lower-cased, with spaces, hyphens, dots and underscores dropped. The
 * query is split into words on spaces and **every** word has to be found, in any one field.
 *
 * It compares what is shown. Nothing here translates: a Chinese query finds Chinese text, so a
 * list that should also be found by another language's name passes that name as a field too.
 */
object SearchMatch {

    /** True when every word of [query] is in at least one of [fields]; a blank query matches. */
    fun matches(query: String, vararg fields: String?): Boolean {
        val words = query.trim().split(WHITESPACE).map(::normalize).filter { it.isNotEmpty() }
        if (words.isEmpty()) return true
        val haystacks = fields.mapNotNull { field -> field?.let(::normalize)?.takeIf { it.isNotEmpty() } }
        return words.all { word -> haystacks.any { word in it } }
    }

    /** [text] reduced to what is compared: compatibility-normalised, lower-case, letters and digits. */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    private val WHITESPACE = Regex("\\s+")
}
