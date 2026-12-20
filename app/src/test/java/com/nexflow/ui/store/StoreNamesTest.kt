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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The store takes ASCII lowercase, digits and hyphens; these are the ways people actually type that. */
class StoreNamesTest {
    @Test
    fun `a store name is typed in any case, with spaces, underscores or stray hyphens`() {
        assertEquals("home-wifi", StoreNames.slug("Home WiFi"))
        assertEquals("home-wifi", StoreNames.slug("  home   wifi  "))
        assertEquals("home-wifi", StoreNames.slug("home_wifi"))
        assertEquals("home-wifi", StoreNames.slug("--home--wifi--"))
        assertEquals("home-wifi", StoreNames.slug("home\twifi"))
    }

    @Test
    fun `full-width letters, hyphens and spaces come out the same as half-width`() {
        assertEquals("home-wi-fi", StoreNames.slug("Ｈｏｍｅ－Ｗｉ－Ｆｉ")) // Ｈｏｍｅ－Ｗｉ－Ｆｉ
        assertEquals("home-wifi", StoreNames.slug("home　wifi")) // ideographic space
        assertEquals("abc123", StoreNames.slug("ａｂｃ１２３")) // ａｂｃ１２３
    }

    @Test
    fun `a store name that cannot be made valid says why, and Chinese is the wrong characters, not too short`() {
        assertEquals(StoreNames.SlugProblem.BAD_CHARS, StoreNames.slugProblem("快速付款"))
        assertEquals(StoreNames.SlugProblem.BAD_CHARS, StoreNames.slugProblem("home!"))
        assertEquals(StoreNames.SlugProblem.BAD_CHARS, StoreNames.slugProblem("café"))
        assertEquals(StoreNames.SlugProblem.TOO_SHORT, StoreNames.slugProblem("ab"))
        assertEquals(StoreNames.SlugProblem.TOO_SHORT, StoreNames.slugProblem(""))
        assertEquals(StoreNames.SlugProblem.TOO_LONG, StoreNames.slugProblem("a".repeat(51)))
        assertNull(StoreNames.slugProblem("a".repeat(50)))
        assertNull(StoreNames.slugProblem("Home WiFi"))
    }

    @Test
    fun `whatever the store name check accepts, the store's own rule accepts`() {
        listOf("Home WiFi", "Ｈｏｍｅ－Ｗｉ", "a_b_c", "x-y-z", "a".repeat(50)).forEach {
            assertNull(it, StoreNames.slugProblem(it))
            assertTrue(it, StoreValidator.SLUG.matches(StoreNames.slug(it)))
        }
    }

    @Test
    fun `tags are split by a comma of any width, a semicolon, the ideographic comma or a line break`() {
        val expected = listOf("home", "wifi", "sleep")
        assertEquals(expected, StoreNames.tags("home,wifi,sleep").valid)
        assertEquals(expected, StoreNames.tags("home，wifi，sleep").valid) // ，
        assertEquals(expected, StoreNames.tags("home、wifi、sleep").valid) // 、
        assertEquals(expected, StoreNames.tags("home;wifi；sleep").valid) // ; and ；
        assertEquals(expected, StoreNames.tags("home\nwifi\r\nsleep").valid)
        assertEquals(expected, StoreNames.tags(" home , wifi ,, sleep ,").valid)
    }

    @Test
    fun `a space inside a tag joins its words, so night mode is one tag`() {
        assertEquals(listOf("night-mode"), StoreNames.tags("night mode").valid)
        assertEquals(listOf("night-mode"), StoreNames.tags("night　mode").valid)
        assertEquals(listOf("night-mode", "sleep"), StoreNames.tags("night   mode, sleep").valid)
    }

    @Test
    fun `tags are written the way people write them, with capitals, hashes and full-width letters`() {
        assertEquals(listOf("home", "wifi"), StoreNames.tags("#Home, #WiFi").valid)
        assertEquals(listOf("wifi"), StoreNames.tags("ＷｉＦｉ").valid) // ＷｉＦｉ
        assertEquals(listOf("wi-fi"), StoreNames.tags("Wi-Fi").valid)
        assertEquals(listOf("home"), StoreNames.tags("Home, home, HOME").valid)
    }

    @Test
    fun `a tag that cannot be one is kept as written, not dropped`() {
        val tags = StoreNames.tags("home, 家, wifi!, café")

        assertEquals(listOf("home"), tags.valid)
        assertEquals(listOf("家", "wifi!", "café"), tags.invalid)
        assertFalse(tags.ok)
    }

    @Test
    fun `a tag is at most 30 characters and a flow at most 10 tags`() {
        assertTrue(StoreNames.tags("a".repeat(30)).ok)
        assertEquals(listOf("a".repeat(31)), StoreNames.tags("a".repeat(31)).invalid)

        val eleven = (1..11).joinToString(",") { "t$it" }
        assertTrue(StoreNames.tags(eleven).tooMany)
        assertFalse(StoreNames.tags(eleven).ok)
        assertTrue(StoreNames.tags((1..10).joinToString(",") { "t$it" }).ok)
    }

    @Test
    fun `nothing typed, or only separators and hashes, is no tags and no problem`() {
        listOf("", "   ", ",,,", "，、;", "#", "# , #").forEach {
            val tags = StoreNames.tags(it)
            assertEquals(it, emptyList<String>(), tags.valid)
            assertTrue(it, tags.ok)
        }
    }
}
