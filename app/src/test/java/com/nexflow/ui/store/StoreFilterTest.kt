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
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreListing
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

/** How the store's index is turned into what the screen lists: compatibility, language, order, filter. */
class StoreFilterTest {
    private fun entry(slug: String, title: String = slug, minApp: String = "1.7.1", flavors: List<String> = listOf("github", "play")) =
        StoreIndex.Entry(
            slug = slug, version = 1, author = "a", languages = mapOf("en" to StoreMeta.Text(title)), tags = emptyList(),
            minAppVersion = minApp, flavors = flavors, risks = emptyList(), setupCount = 0,
            bundle = "bundles/$slug-1.json", sha256 = "",
        )
    private fun item(slug: String, en: String, zh: String? = null, tags: List<String> = emptyList(), installed: Int? = null, version: Int = 1) =
        StoreItem(
            StoreIndex.Entry(
                slug = slug, version = version, author = "a",
                languages = buildMap {
                    put("en", StoreMeta.Text(en, "$en description"))
                    if (zh != null) put("zh-TW", StoreMeta.Text(zh))
                },
                tags = tags, minAppVersion = "1.7.1", flavors = listOf("github"), risks = emptyList(),
                setupCount = 0, bundle = "bundles/$slug-$version.json", sha256 = "",
            ),
            StoreCompatibility.OK,
            installed,
        )

    private val state = StoreUiState(
        loading = false,
        items = listOf(
            item("bedtime-quiet", "Bedtime quiet", "睡前安靜模式", listOf("sleep", "sound")),
            item("low-battery-saver", "Low battery saver", tags = listOf("battery")),
            item("home-wifi-ringer", "Home Wi-Fi ringer", tags = listOf("sound", "wifi")),
        ),
        featured = listOf("home-wifi-ringer"),
    )

    @Test
    fun `browsing shows featured flows apart from the rest`() {
        val s = StoreFilter.sections(state, "", null, Locale.US)
        assertEquals(listOf("home-wifi-ringer"), s.featured.map { it.entry.slug })
        assertEquals(listOf("bedtime-quiet", "low-battery-saver"), s.others.map { it.entry.slug })
    }

    @Test
    fun `a search matches the title shown, in any case, and every word must match`() {
        assertEquals(listOf("bedtime-quiet"), StoreFilter.sections(state, "睡前", null, Locale.TAIWAN).others.map { it.entry.slug })
        assertEquals(listOf("low-battery-saver"), StoreFilter.sections(state, "BATTERY saver", null, Locale.US).others.map { it.entry.slug })
        assertTrue(StoreFilter.sections(state, "battery quiet", null, Locale.US).isEmpty)
    }

    @Test
    fun `a tag narrows to one flat list, featured first`() {
        val s = StoreFilter.sections(state, "", "sound", Locale.US)
        assertTrue(s.featured.isEmpty())
        assertEquals(listOf("home-wifi-ringer", "bedtime-quiet"), s.others.map { it.entry.slug })
    }

    @Test
    fun `tags are listed once each, sorted`() {
        assertEquals(listOf("battery", "sleep", "sound", "wifi"), state.tags)
    }

    @Test
    fun `an older installed version means an update`() {
        assertTrue(item("x", "X", installed = 1, version = 2).updateAvailable)
        assertFalse(item("x", "X", installed = 2, version = 2).updateAvailable)
        assertTrue(item("x", "X", installed = 2, version = 2).installed)
    }

    // ---- StoreListing ----

    @Test
    fun `a flow needing a newer app or another build cannot be installed`() {
        assertEquals(StoreCompatibility.OK, StoreListing.compatibility(entry("a", minApp = "1.8.0"), "1.8.0", "play"))
        assertEquals(StoreCompatibility.OK, StoreListing.compatibility(entry("a", minApp = "1.7.1"), "1.10.0", "play"))
        assertEquals(StoreCompatibility.NEEDS_APP_UPDATE, StoreListing.compatibility(entry("a", minApp = "1.9.0"), "1.8.0", "play"))
        assertEquals(
            StoreCompatibility.NOT_IN_THIS_BUILD,
            StoreListing.compatibility(entry("a", flavors = listOf("github")), "1.8.0", "play"),
        )
    }

    @Test
    fun `Chinese locales map to the right script`() {
        assertEquals("zh-TW", StoreListing.storeLanguage(Locale.forLanguageTag("zh-TW")))
        assertEquals("zh-TW", StoreListing.storeLanguage(Locale.forLanguageTag("zh-Hant")))
        assertEquals("zh-TW", StoreListing.storeLanguage(Locale.forLanguageTag("zh-HK")))
        assertEquals("zh-CN", StoreListing.storeLanguage(Locale.forLanguageTag("zh-CN")))
        assertEquals("zh-CN", StoreListing.storeLanguage(Locale.forLanguageTag("zh-Hans-SG")))
        assertEquals("ja", StoreListing.storeLanguage(Locale.JAPAN))
    }

    @Test
    fun `text falls back through the store's languages, and says which it used`() {
        val texts = mapOf("ja" to StoreMeta.Text("ja"), "zh-CN" to StoreMeta.Text("zh-CN"), "en" to StoreMeta.Text("en"))
        assertEquals("ja", StoreListing.text(texts, Locale.JAPAN)?.language)
        assertEquals("en", StoreListing.text(texts, Locale.forLanguageTag("zh-TW"))?.language)
        assertEquals("zh-CN", StoreListing.text(texts - "en", Locale.forLanguageTag("zh-TW"))?.language)
        assertEquals("ko", StoreListing.text(mapOf("ko" to StoreMeta.Text("ko")), Locale.US)?.language)
    }

    @Test
    fun `featured flows come first in the store's order`() {
        val index = StoreIndex(
            generatedAt = "2026-12-03T00:00:00Z",
            flows = listOf(entry("c", "Charlie"), entry("a", "alpha"), entry("b", "Bravo"), entry("z", "Zulu")),
            featured = listOf("z", "b"),
        )
        assertEquals(listOf("z", "b", "a", "c"), StoreListing.ordered(index, Locale.US).map { it.slug })
    }
}
