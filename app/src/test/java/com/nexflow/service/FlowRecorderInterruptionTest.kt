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

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.view.accessibility.AccessibilityEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.shadows.ShadowToast

/**
 * Switching the accessibility service off in the middle of a recording used to be silent: the
 * floating bar vanished, the steps were dropped and nothing said why — unlike every other flow,
 * which tells the user what permission is missing. The recorder now says so.
 */
@RunWith(AndroidJUnit4::class)
class FlowRecorderInterruptionTest {

    /** A real service, so the overlay has a context and a window manager to work with. */
    private class FakeService : AccessibilityService() {
        override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
        override fun onInterrupt() = Unit
    }

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val recorder = FlowRecorder(context, mockk(relaxed = true))
    private val service = Robolectric.setupService(FakeService::class.java)

    @Before
    fun clearToasts() = ShadowToast.reset()

    @Test
    fun `switching the service off mid-recording says the recording was dropped`() {
        recorder.connected(service)
        assertTrue(recorder.start())
        assertTrue(recorder.state.value.recording)

        recorder.disconnected(service)

        assertFalse(recorder.state.value.recording)
        assertEquals(context.getString(R.string.recording_interrupted), ShadowToast.getTextOfLatestToast())
    }

    @Test
    fun `the service unbinding and then being destroyed only says it once`() {
        recorder.connected(service)
        recorder.start()

        recorder.disconnected(service) // onUnbind
        recorder.disconnected(service) // onDestroy

        assertEquals(1, ShadowToast.shownToastCount())
    }

    @Test
    fun `no recording in progress means nothing to report`() {
        recorder.connected(service)

        recorder.disconnected(service)

        assertEquals(0, ShadowToast.shownToastCount())
    }
}
