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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SearchMatchTest {

    @Test
    fun `a blank query matches everything, even a row with no text`() {
        assertTrue(SearchMatch.matches("", "anything"))
        assertTrue(SearchMatch.matches("   ", null))
        assertTrue(SearchMatch.matches("", *emptyArray<String?>()))
    }

    @Test
    fun `case does not matter`() {
        assertTrue(SearchMatch.matches("GPT", "gpt-6-luna"))
        assertTrue(SearchMatch.matches("gpt", "GPT-6-Luna"))
    }

    @Test
    fun `hyphens, dots, spaces and underscores are not compared`() {
        assertTrue(SearchMatch.matches("wifi", "Wi-Fi"))
        // The non-breaking hyphen the translations use is not the one on the keyboard.
        assertTrue(SearchMatch.matches("wi-fi", "Wi‑Fi connected"))
        assertTrue(SearchMatch.matches("gpt-6.3", "gpt-6.3-astra"))
        assertTrue(SearchMatch.matches("wb sunny", "wb_sunny"))
        assertTrue(SearchMatch.matches("wbsunny", "wb sunny"))
    }

    @Test
    fun `full-width and half-width are the same text`() {
        assertTrue(SearchMatch.matches("ＮＦＣ", "NFC tag"))
        assertTrue(SearchMatch.matches("nfc", "ＮＦＣ 標籤"))
    }

    @Test
    fun `chinese and japanese are found as written`() {
        assertTrue(SearchMatch.matches("電量", "電量低於一定值"))
        assertTrue(SearchMatch.matches("スマホ", "スマホを充電"))
        assertFalse(SearchMatch.matches("電量", "Battery level"))
    }

    @Test
    fun `every word has to be found, in any one field`() {
        assertTrue(SearchMatch.matches("claude sonnet", "Claude Sonnet 5.5", "claude-sonnet-5-5"))
        // One word in the name, the other only in the id.
        assertTrue(SearchMatch.matches("sonnet 5-5", "Sonnet", "claude-sonnet-5-5"))
        assertFalse(SearchMatch.matches("claude opus", "Claude Sonnet 5.5", "claude-sonnet-5-5"))
    }

    @Test
    fun `a missing field is skipped, not an error`() {
        assertTrue(SearchMatch.matches("luna", null, "gpt-6-luna"))
        assertFalse(SearchMatch.matches("luna", null, null))
    }

    @Test
    fun `a query of only punctuation filters nothing`() {
        assertTrue(SearchMatch.matches("-", "gpt-6-luna"))
    }

    @Test
    fun `normalize keeps letters and digits only`() {
        assertEquals("wifi6", SearchMatch.normalize(" Wi‑Fi 6! "))
    }
}
