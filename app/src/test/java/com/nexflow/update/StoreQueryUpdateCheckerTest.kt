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

import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class StoreQueryUpdateCheckerTest {

    private class MemoryPrefs : UpdatePrefs {
        override var enabled = true
        override var checkedAt = 0L
        override var etag: String? = null
        override var latestVersion: String? = null
        override var skipped: String? = null
    }

    private val prefs = MemoryPrefs()
    private var answer: StoreAnswer = StoreAnswer.Newer(42)

    private fun checker() = StoreQueryUpdateChecker(
        query = { answer },
        storeUri = "market://details?id=com.example",
        storeFallbackUri = "https://play.example/store/apps/details?id=com.example",
        prefs = prefs,
        clock = { 1_000L },
    )

    @Test
    fun `a newer store build is the update, with only the store to go to`() = runTest {
        val checker = checker()

        checker.checkIfDue()

        val info = (checker.state.value as UpdateState.Available).info
        assertEquals("42", info.id)
        assertNull(info.displayVersion)
        assertEquals("market://details?id=com.example", info.uri)
        assertEquals("https://play.example/store/apps/details?id=com.example", info.fallbackUri)
        assertEquals(info, checker.banner.value)
    }

    @Test
    fun `nothing newer is up to date`() = runTest {
        answer = StoreAnswer.UpToDate
        val checker = checker()

        checker.checkNow()

        assertEquals(UpdateState.UpToDate(1_000L), checker.state.value)
        assertNull(checker.banner.value)
    }

    @Test
    fun `an automatic failure says nothing, a manual one does`() = runTest {
        answer = StoreAnswer.Failed
        val checker = checker()

        checker.checkIfDue()
        assertEquals(UpdateState.Idle, checker.state.value)

        checker.checkNow()
        assertEquals(UpdateState.Failed, checker.state.value)
    }

    @Test
    fun `skipping hides that build only`() = runTest {
        val checker = checker()
        checker.checkIfDue()

        checker.skip("42")
        assertNull(checker.banner.value)

        answer = StoreAnswer.Newer(43)
        checker.checkIfDue()
        assertEquals("43", checker.banner.value?.id)
    }

    @Test
    fun `an exception from the store is a failure, not a crash`() = runTest {
        val checker = StoreQueryUpdateChecker(
            query = { throw IllegalStateException("no store") },
            storeUri = "market://x",
            storeFallbackUri = "https://x",
            prefs = prefs,
            clock = { 0L },
        )

        checker.checkNow()

        assertEquals(UpdateState.Failed, checker.state.value)
    }

    /** The setting is for a request this app makes to a server; the store query is not one. */
    @Test
    fun `there is no switch for it`() {
        val checker = checker()

        assertFalse(checker.autoCheckConfigurable)
        assertFalse(checker.managedExternally)
        checker.setAutoCheckEnabled(false)
        assertTrue(checker.autoCheckEnabled.value)
    }
}
