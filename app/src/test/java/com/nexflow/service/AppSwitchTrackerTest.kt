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
package com.nexflow.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AppSwitchTrackerTest {
    private val tracker = AppSwitchTracker()

    @Before
    fun firstStepInChrome() {
        // The first step only decides where the flow starts; it is never a switch.
        assertFalse(tracker.beforeStep("chrome", 1_000, launchable = true))
    }

    @Test
    fun `going through the home screen to another app is a switch`() {
        tracker.onSystemWindow()
        tracker.onWindow("line", 2_000)
        assertTrue(tracker.beforeStep("line", 2_500, launchable = true))
    }

    @Test
    fun `an app that opens right after a tap was opened by it`() {
        tracker.onWindow("line", 1_800)
        assertFalse(tracker.beforeStep("line", 2_000, launchable = true))
    }

    @Test
    fun `an app that appears long after the last action was switched to by the user`() {
        // A gesture-bar swipe: no home screen in between.
        tracker.onWindow("line", 1_000 + AppSwitchTracker.LAUNCH_WINDOW_MS + 1)
        assertTrue(tracker.beforeStep("line", 6_000, launchable = true))
    }

    @Test
    fun `a screen with no launcher entry cannot be brought forward`() {
        tracker.onSystemWindow()
        assertFalse(tracker.beforeStep("share-sheet", 2_000, launchable = false))
    }

    @Test
    fun `a share sheet that appears long after the last action means a tap was missed`() {
        tracker.onWindow("chooser", 1_000 + AppSwitchTracker.LAUNCH_WINDOW_MS + 1)
        assertEquals("chrome", tracker.missedActionIn("chooser", launchable = false))
    }

    @Test
    fun `a screen right after a tap, or through the system, is not a missed tap`() {
        tracker.onWindow("chooser", 1_500)
        assertNull(tracker.missedActionIn("chooser", launchable = false))
        tracker.onWindow("chooser", 1_000 + AppSwitchTracker.LAUNCH_WINDOW_MS + 1)
        tracker.onSystemWindow()
        assertNull(tracker.missedActionIn("chooser", launchable = false))
    }

    @Test
    fun `an app with a launcher entry is a switch, not a missed tap`() {
        tracker.onWindow("line", 1_000 + AppSwitchTracker.LAUNCH_WINDOW_MS + 1)
        assertNull(tracker.missedActionIn("line", launchable = true))
    }

    @Test
    fun `returning to the same app is not a switch`() {
        tracker.onSystemWindow()
        assertFalse(tracker.beforeStep("chrome", 2_000, launchable = true))
    }

    @Test
    fun `passing through the system once does not mark every later step`() {
        tracker.onSystemWindow()
        assertTrue(tracker.beforeStep("line", 2_000, launchable = true))
        assertFalse(tracker.beforeStep("chrome", 2_500, launchable = true))
    }
}
