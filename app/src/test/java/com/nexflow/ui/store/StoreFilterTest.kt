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
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.Locale

class StoreFilterTest {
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
}
