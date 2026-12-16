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
package com.nexflow.update

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class VersionCompareTest {

    @Test
    fun `a higher part makes it newer, compared as numbers`() {
        assertTrue(VersionCompare.isNewer("1.9.1", "1.9.0"))
        assertTrue(VersionCompare.isNewer("1.10.0", "1.9.0"))
        assertTrue(VersionCompare.isNewer("2.0.0", "1.99.99"))
    }

    @Test
    fun `the same or an older version is not newer`() {
        assertFalse(VersionCompare.isNewer("1.9.0", "1.9.0"))
        assertFalse(VersionCompare.isNewer("1.8.9", "1.9.0"))
        assertFalse(VersionCompare.isNewer("1.9.0", "1.10.0"))
    }

    @Test
    fun `a leading v is how tags are written and does not matter`() {
        assertTrue(VersionCompare.isNewer("v1.9.1", "1.9.0"))
        assertEquals("1.9.1", VersionCompare.normalize("v1.9.1"))
        assertEquals("1.9.1", VersionCompare.normalize("1.9.1"))
    }

    /** What the server sends is untrusted: anything that is not a plain version is never newer. */
    @Test
    fun `anything that is not a plain three part version is not a version`() {
        val notVersions = listOf(
            "", "v", "1.9", "1.9.1.2", "1.9.1-beta", "1.9.1+build", "1.9.x", " 1.9.1", "1.9.1 ", "1.9.1\n",
            "V1.9.1", "../1.9.1", "1.9.1/../../x", "https://evil.test", "１.９.１", "-1.9.1",
            "1234567.0.0", "9".repeat(10_000),
        )
        for (text in notVersions) {
            assertNull(VersionCompare.normalize(text), "normalize(\"${text.take(40)}\")")
            assertFalse(VersionCompare.isNewer(text, "1.0.0"), "isNewer(\"${text.take(40)}\")")
        }
    }

    @Test
    fun `when the running version is not understood nothing is newer`() {
        assertFalse(VersionCompare.isNewer("9.9.9", "dev"))
        assertFalse(VersionCompare.isNewer("9.9.9", "1.9.0-debug"))
    }
}
