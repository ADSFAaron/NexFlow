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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class IconKeywordsTest {

    private val zh = IconKeywords.parse(
        listOf(
            "car|車,汽車,轎車",
            "bus|公車,巴士",
            "train|火車",
            "wifi|Wi-Fi,無線網路",
        ),
    )

    @Test
    fun `a query finds every word that has a term it is part of`() {
        // 車 is part of 汽車, 公車 and 火車, so it means car, bus and train.
        assertEquals(setOf("car", "bus", "train"), zh.wordsFor("車"))
        assertEquals(setOf("car"), zh.wordsFor("汽車"))
        assertEquals(setOf("bus"), zh.wordsFor("巴"))
    }

    @Test
    fun `a query that is part of no term means nothing`() {
        assertTrue(zh.wordsFor("貓").isEmpty())
        assertTrue(zh.wordsFor("").isEmpty())
        assertTrue(zh.wordsFor("   ").isEmpty())
        assertTrue(IconKeywords.EMPTY.wordsFor("車").isEmpty())
    }

    @Test
    fun `terms are compared the way every search box compares`() {
        // Case, a hyphen and full-width letters do not matter.
        assertEquals(setOf("wifi"), zh.wordsFor("wifi"))
        assertEquals(setOf("wifi"), zh.wordsFor("WI-FI"))
        assertEquals(setOf("wifi"), zh.wordsFor("ＷＩ－ＦＩ"))
    }

    @Test
    fun `a malformed item is skipped, the rest still work`() {
        val k = IconKeywords.parse(listOf("no delimiter here", "|noword", "  |x", "car|", "bus|公車"))
        assertEquals(setOf("bus"), k.wordsFor("公車"))
        assertTrue(k.wordsFor("noword").isEmpty())
    }

    @Test
    fun `an icon named one by one is found by its own term, and only that icon`() {
        val k = IconKeywords.parse(items = emptyList(), iconNames = listOf("nightlight|夜燈,夜間照明"))

        assertEquals(listOf("nightlight"), FlowIcons.search("夜間", k))
    }

    @Test
    fun `the two tables are added together, once each, in catalog order`() {
        val k = IconKeywords.parse(listOf("car|車"), listOf("directions_car|車", "nightlight|車燈"))

        val found = FlowIcons.search("車", k)

        assertTrue("car_rental" in found)
        assertTrue("nightlight" in found)
        assertEquals(FlowIcons.keys.filter { it in found }, found)
    }

    @Test
    fun `a comment line is not an entry, even with a bar in it`() {
        val k = IconKeywords.parse(emptyList(), listOf("# each line is icon_key|term,term"))

        assertTrue(k.iconsFor("term").isEmpty())
    }

    @Test
    fun `wordOf reads the left of an item`() {
        assertEquals("car", IconKeywords.wordOf("Car|車"))
        assertNull(IconKeywords.wordOf("車"))
        assertNull(IconKeywords.wordOf("|車"))
    }

    // --- through FlowIcons.search, with the real catalog ---

    @Test
    fun `the Chinese word for a car finds car icons, which it could not before`() {
        assertTrue(FlowIcons.search("汽車").isEmpty(), "without a table a Chinese query finds nothing")

        val found = FlowIcons.search("汽車", zh)

        assertTrue("directions_car" in found)
        assertTrue("car_rental" in found)
    }

    @Test
    fun `a keyword matches a whole piece of the name, not letters inside a piece`() {
        // credit_card has the letters c-a-r inside its second piece, "card", which is not "car".
        val found = FlowIcons.search("汽車", zh)

        assertFalse("credit_card" in found)
        assertFalse("card_giftcard" in found)
    }

    @Test
    fun `one character finds every vehicle it is part of`() {
        val found = FlowIcons.search("車", zh)

        assertTrue("directions_car" in found)
        assertTrue("directions_bus" in found)
        assertTrue("train" in found)
    }

    @Test
    fun `English search is unchanged when keywords are given, and the two are added together`() {
        val plain = FlowIcons.search("car")
        val withKeywords = FlowIcons.search("car", zh)

        assertEquals(plain, withKeywords)
        assertTrue("directions_car" in withKeywords)
        // Both kinds of match, once each, in catalog order.
        val mixed = FlowIcons.search("wifi", zh)
        assertEquals(mixed.distinct(), mixed)
        assertEquals(FlowIcons.keys.filter { it in mixed }, mixed)
    }

    @Test
    fun `a blank query is still the whole catalog`() {
        assertEquals(FlowIcons.keys, FlowIcons.search("  ", zh))
    }
}
