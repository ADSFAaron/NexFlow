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

import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The per-language icon keyword tables are hand-written data, so a typo does not fail anything on
 * its own: a word that is not part of any icon's name just never matches. This checks each
 * language's table against the catalog, so that a mistake fails here rather than silently
 * leaving a search that finds nothing.
 */
@RunWith(AndroidJUnit4::class)
class IconKeywordsResourcesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val pieces: Set<String> = FlowIcons.keys.flatMap { it.split('_') }.toSet()

    private fun resources(tag: String): Resources {
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        return context.createConfigurationContext(config).resources
    }

    /** The table a user of [tag] gets. */
    private fun items(tag: String): List<String> = resources(tag).getStringArray(R.array.icon_keywords).asList()

    /** The icon-by-icon lines a user of [tag] gets, without the comments. */
    private fun iconNames(tag: String): List<String> = resources(tag).openRawResource(R.raw.icon_names)
        .bufferedReader().use { it.readLines() }.filterNot { it.startsWith('#') }

    private val languages = listOf("en", "zh-TW", "zh-CN", "ja")

    @Test
    fun `every item of every language is word-bar-terms`() {
        languages.forEach { tag ->
            items(tag).forEach { item ->
                assertNotNull("$tag: not word|terms: $item", IconKeywords.wordOf(item))
                val terms = item.substringAfter('|').split(',').map { it.trim() }
                assertTrue("$tag: no terms: $item", terms.isNotEmpty() && terms.all { it.isNotEmpty() })
            }
        }
    }

    @Test
    fun `every word is a piece of at least one icon name`() {
        languages.forEach { tag ->
            val dead = items(tag).mapNotNull { IconKeywords.wordOf(it) }.filter { it !in pieces }
            assertTrue("$tag: words that match no icon (typo?): $dead", dead.isEmpty())
        }
    }

    @Test
    fun `no word is listed twice in one language`() {
        languages.forEach { tag ->
            val words = items(tag).mapNotNull { IconKeywords.wordOf(it) }
            val duplicates = words.groupBy { it }.filterValues { it.size > 1 }.keys
            assertTrue("$tag: listed twice: $duplicates", duplicates.isEmpty())
        }
    }

    @Test
    fun `the tables cover the same concepts in every language`() {
        // English only has synonyms, so it is not held to the others' list; the three that
        // translate the same table must line up word for word.
        val zhTw = items("zh-TW").mapNotNull { IconKeywords.wordOf(it) }.toSet()
        listOf("zh-CN", "ja").forEach { tag ->
            val words = items(tag).mapNotNull { IconKeywords.wordOf(it) }.toSet()
            assertEquals("$tag differs from zh-TW only in: ${(words - zhTw) + (zhTw - words)}", zhTw, words)
        }
    }

    @Test
    fun `every icon-by-icon line names a different icon in the catalog`() {
        val catalog = FlowIcons.keys.toSet()
        listOf("zh-TW", "zh-CN").forEach { tag ->
            val keys = iconNames(tag).map { line ->
                val key = IconKeywords.wordOf(line)
                assertNotNull("$tag: not key|terms: $line", key)
                key!!
            }
            assertTrue("$tag: nothing loaded", keys.size > 2000)
            assertEquals("$tag: listed twice", keys.size, keys.toSet().size)
            assertTrue("$tag: not in the catalog: ${keys - catalog}", catalog.containsAll(keys))
        }
        listOf("en", "ja").forEach { tag -> assertEquals(tag, emptyList<String>(), iconNames(tag)) }
    }

    @Test
    fun `Chinese finds icons the word table does not reach`() {
        fun finds(tag: String, query: String, key: String) =
            key in FlowIcons.search(query, IconKeywords.load(resources(tag)))

        assertTrue(finds("zh-TW", "夜間", "nightlight"))
        assertTrue(finds("zh-CN", "夜间", "nightlight"))
        assertTrue(finds("zh-TW", "簡訊", "textsms"))
        assertTrue(finds("zh-CN", "短信", "textsms"))
        // The word table still answers for what the generated one does not have.
        assertTrue(finds("zh-TW", "車", "car_rental"))
    }

    @Test
    fun `each language finds an everyday icon by its own word`() {
        fun finds(tag: String, query: String, key: String): Boolean {
            val keywords = IconKeywords.parse(items(tag))
            return key in FlowIcons.search(query, keywords)
        }

        assertTrue(finds("zh-TW", "車", "directions_car"))
        assertTrue(finds("zh-TW", "鬧鐘", "alarm"))
        assertTrue(finds("zh-TW", "電池", "battery_full"))
        assertTrue(finds("zh-CN", "车", "directions_car"))
        assertTrue(finds("zh-CN", "闹钟", "alarm"))
        assertTrue(finds("ja", "車", "directions_car"))
        assertTrue(finds("ja", "アラーム", "alarm"))
        assertTrue(finds("en", "vehicle", "directions_car"))
    }
}
