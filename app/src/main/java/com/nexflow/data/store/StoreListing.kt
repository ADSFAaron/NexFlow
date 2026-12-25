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
package com.nexflow.data.store

import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.appVersionOrder
import java.util.Locale

/** Whether this build can install a store flow. */
enum class StoreCompatibility {
    OK,

    /** The flow uses something added in a later NexFlow. */
    NEEDS_APP_UPDATE,

    /** The flow uses something this flavor leaves out (for example SMS in the Play build). */
    NOT_IN_THIS_BUILD,
}

/** A flow's title and description in the language picked for the user, and which one that is. */
data class StoreText(val language: String, val text: StoreMeta.Text)

object StoreListing {

    fun compatibility(entry: StoreIndex.Entry, appVersion: String, flavor: String): StoreCompatibility = when {
        flavor !in entry.flavors -> StoreCompatibility.NOT_IN_THIS_BUILD
        appVersionOrder.compare(appVersion, entry.minAppVersion) < 0 -> StoreCompatibility.NEEDS_APP_UPDATE
        else -> StoreCompatibility.OK
    }

    /**
     * The store language for an app [locale]: Traditional Chinese for zh-Hant, TW, HK and MO,
     * Simplified for any other Chinese, otherwise the bare language.
     */
    fun storeLanguage(locale: Locale): String = when (locale.language) {
        "zh" -> if (locale.script == "Hant" || locale.country in setOf("TW", "HK", "MO")) "zh-TW" else "zh-CN"
        else -> locale.language
    }

    /**
     * The user's language if the author wrote it, else the first of the store's languages in its
     * fallback order, else whatever the author did write. Null only for a flow with no text, which
     * the store's validator never publishes.
     */
    fun text(languages: Map<String, StoreMeta.Text>, locale: Locale): StoreText? {
        val order = listOf(storeLanguage(locale)) + StoreJson.LANGUAGES + languages.keys.sorted()
        val language = order.firstOrNull { it in languages } ?: return null
        return StoreText(language, languages.getValue(language))
    }

    /** One text out of a language-to-text map, in the same order as [text]. Null when none has any. */
    fun pick(texts: Map<String, String>, locale: Locale): String? {
        val order = listOf(storeLanguage(locale)) + StoreJson.LANGUAGES + texts.keys.sorted()
        return order.firstNotNullOfOrNull { texts[it]?.takeIf(String::isNotBlank) }
    }

    /** Featured flows first, in the store's order, then the rest by title as the user reads it. */
    fun ordered(index: StoreIndex, locale: Locale): List<StoreIndex.Entry> {
        val featured = index.featured.withIndex().associate { (i, slug) -> slug to i }
        return index.flows.sortedWith(
            compareBy<StoreIndex.Entry> { featured[it.slug] ?: Int.MAX_VALUE }
                .thenBy { text(it.languages, locale)?.text?.title?.lowercase(locale) ?: it.slug },
        )
    }
}
