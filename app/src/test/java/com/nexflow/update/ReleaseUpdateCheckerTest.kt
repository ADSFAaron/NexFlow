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

class ReleaseUpdateCheckerTest {

    private class MemoryPrefs : UpdatePrefs {
        override var enabled = true
        override var checkedAt = 0L
        override var etag: String? = null
        override var latestVersion: String? = null
        override var skipped: String? = null
    }

    private val prefs = MemoryPrefs()
    private var now = 100 * DAY
    private var managed = false
    private var answer: ReleaseFetch = ReleaseFetch.Latest("v1.9.1", etag = "\"e1\"")
    private val etagsSent = mutableListOf<String?>()
    private var requests = 0

    private fun checker(current: String = "1.9.0") = ReleaseUpdateChecker(
        fetch = { etag ->
            requests++
            etagsSent += etag
            answer
        },
        pageUrl = { "https://example.test/releases/v$it" },
        prefs = prefs,
        currentVersion = current,
        isManagedExternally = { managed },
        clock = { now },
    )

    // ---- the automatic check ----

    @Test
    fun `a newer release shows up as the update and the banner`() = runTest {
        val checker = checker()

        checker.checkIfDue()

        val available = checker.state.value as UpdateState.Available
        assertEquals("1.9.1", available.info.displayVersion)
        assertEquals("https://example.test/releases/v1.9.1", available.info.uri)
        assertEquals(available.info, checker.banner.value)
    }

    @Test
    fun `the same version is up to date and has no banner`() = runTest {
        answer = ReleaseFetch.Latest("v1.9.0", null)
        val checker = checker()

        checker.checkIfDue()

        assertEquals(UpdateState.UpToDate(now), checker.state.value)
        assertNull(checker.banner.value)
    }

    @Test
    fun `it asks at most once a day`() = runTest {
        val checker = checker()
        checker.checkIfDue()
        now += DAY - 1
        checker.checkIfDue()
        assertEquals(1, requests)

        now += 1
        checker.checkIfDue()
        assertEquals(2, requests)
    }

    @Test
    fun `a failure is silent and is not retried for half an hour`() = runTest {
        answer = ReleaseFetch.Failed
        val checker = checker()

        checker.checkIfDue()

        assertEquals(UpdateState.Idle, checker.state.value)
        assertNull(checker.banner.value)
        assertEquals(0L, prefs.checkedAt)

        now += ReleaseUpdateChecker.RETRY_MS - 1
        checker.checkIfDue()
        assertEquals(1, requests)

        answer = ReleaseFetch.Latest("v1.9.1", null)
        now += 1
        checker.checkIfDue()
        assertEquals(2, requests)
        assertTrue(checker.state.value is UpdateState.Available)
    }

    @Test
    fun `a failure after a success keeps what the success found`() = runTest {
        val checker = checker()
        checker.checkIfDue()
        now += DAY
        answer = ReleaseFetch.Failed

        checker.checkIfDue()

        assertTrue(checker.state.value is UpdateState.Available)
        assertTrue(checker.banner.value != null)
    }

    @Test
    fun `a last check in the future counts as never`() = runTest {
        prefs.checkedAt = now + 5 * DAY
        val checker = checker()

        checker.checkIfDue()

        assertEquals(1, requests)
    }

    @Test
    fun `switched off, the automatic check sends nothing at all`() = runTest {
        val checker = checker()
        checker.setAutoCheckEnabled(false)

        checker.checkIfDue()

        assertEquals(0, requests)
        assertFalse(checker.autoCheckEnabled.value)
        assertFalse(prefs.enabled)
    }

    @Test
    fun `when Obtainium tracks the app the automatic check sends nothing and shows nothing`() = runTest {
        managed = true
        val checker = checker()

        checker.checkIfDue()

        assertEquals(0, requests)
        assertNull(checker.banner.value)
        assertTrue(checker.managedExternally)
    }

    @Test
    fun `a remembered update is shown on a cold start without asking again`() = runTest {
        prefs.latestVersion = "1.9.1"
        prefs.checkedAt = now - 1_000

        val checker = checker()

        assertTrue(checker.state.value is UpdateState.Available)
        assertTrue(checker.banner.value != null)
        assertEquals(0, requests)
    }

    @Test
    fun `once the app is that version the remembered update is gone`() = runTest {
        prefs.latestVersion = "1.9.1"
        prefs.checkedAt = now - 1_000

        val checker = checker(current = "1.9.1")

        assertEquals(UpdateState.UpToDate(prefs.checkedAt), checker.state.value)
        assertNull(checker.banner.value)
    }

    // ---- what the server says is untrusted ----

    @Test
    fun `a tag that is not a plain version is a failure, not an update`() = runTest {
        for (tag in listOf("v1.9.1-beta", "latest", "../../etc", "1.9.1 <script>", "v99.0.0\nx")) {
            answer = ReleaseFetch.Latest(tag, "\"x\"")
            val checker = checker()

            checker.checkNow()

            assertEquals(UpdateState.Failed, checker.state.value, tag)
            assertNull(checker.banner.value, tag)
            assertNull(prefs.latestVersion, tag)
            assertNull(prefs.etag, tag)
            now += DAY
        }
    }

    @Test
    fun `the page to open is built from the checked version, not taken from the answer`() = runTest {
        answer = ReleaseFetch.Latest("v1.9.1", null)
        val checker = checker()

        checker.checkNow()

        val info = (checker.state.value as UpdateState.Available).info
        assertEquals("https://example.test/releases/v1.9.1", info.uri)
    }

    // ---- ETag ----

    @Test
    fun `the etag is sent back and 304 keeps the update`() = runTest {
        val checker = checker()
        checker.checkIfDue()
        now += DAY
        answer = ReleaseFetch.NotModified

        checker.checkIfDue()

        assertEquals(listOf(null, "\"e1\""), etagsSent)
        assertTrue(checker.state.value is UpdateState.Available)
        assertEquals(now, prefs.checkedAt)
    }

    @Test
    fun `an etag with no answer to go with it is not sent`() = runTest {
        prefs.etag = "\"orphan\""

        checker().checkIfDue()

        assertEquals(listOf<String?>(null), etagsSent)
    }

    // ---- skipping ----

    @Test
    fun `skipping hides the banner for that version only`() = runTest {
        val checker = checker()
        checker.checkIfDue()

        checker.skip("1.9.1")

        assertNull(checker.banner.value)
        assertTrue(checker.state.value is UpdateState.Available)

        now += DAY
        answer = ReleaseFetch.Latest("v1.9.2", null)
        checker.checkIfDue()
        assertEquals("1.9.2", checker.banner.value?.id)
    }

    // ---- the manual check ----

    @Test
    fun `asking by hand ignores the daily interval and reports a failure`() = runTest {
        val checker = checker()
        checker.checkIfDue()
        now += 11_000
        answer = ReleaseFetch.Failed

        checker.checkNow()

        assertEquals(2, requests)
        assertEquals(UpdateState.Failed, checker.state.value)
    }

    @Test
    fun `asking by hand twice in a row sends one request`() = runTest {
        val checker = checker()

        checker.checkNow()
        checker.checkNow()

        assertEquals(1, requests)
    }

    @Test
    fun `asking by hand still works when switched off or tracked by Obtainium`() = runTest {
        managed = true
        val checker = checker()
        checker.setAutoCheckEnabled(false)

        checker.checkNow()

        assertEquals(1, requests)
        assertTrue(checker.state.value is UpdateState.Available)
        // The banner stays away: Obtainium already tells the user.
        assertNull(checker.banner.value)
    }

    @Test
    fun `asking by hand shows a skipped version in the state but not as a banner`() = runTest {
        prefs.skipped = "1.9.1"
        val checker = checker()

        checker.checkNow()

        assertTrue(checker.state.value is UpdateState.Available)
        assertNull(checker.banner.value)
    }

    private companion object {
        const val DAY = 24 * 60 * 60 * 1000L
    }
}
