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
package com.nexflow.smoke

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Does the build R8 produced start and do its job? Everything else in the project tests code that
 * was never shrunk, under a test Application; a keep rule missing from proguard-rules.pro shows up
 * only here. One journey through what the app is for, and no more: details belong in cheaper tests.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class ReleaseSmokeTest {

    private val app = AppUnderTest()

    @Test
    fun aNewFlowRunsIsLoggedAndSurvivesARestart() {
        app.reset()
        try {
            firstRun()
            createFlow(FLOW)
            runFlow()
            assertLoggedAsSuccess(FLOW)
            assertKeptAfterRestart(FLOW)
        } catch (failure: Throwable) {
            // "Not on screen" is what a crash looks like from here. Say so when that is the reason.
            val exits = app.failures()
            if (exits.isEmpty()) throw failure
            throw AssertionError("${app.packageName} died: $exits", failure)
        }
        assertEquals(emptyList<String>(), app.failures())
    }

    private fun firstRun() {
        app.launch()
        app.find(app.text(R.string.onboarding_welcome_title))
        app.tap(app.text(R.string.onboarding_next))
        app.find(app.text(R.string.onboarding_how_title))
        app.tap(app.text(R.string.onboarding_next))
        app.tap(app.text(R.string.onboarding_get_started))
        app.find(app.text(R.string.flows_title))
    }

    private fun createFlow(name: String) {
        app.tap(app.described(R.string.flows_open_actions))
        app.tap(app.text(R.string.flows_new_flow))
        app.find(app.text(R.string.field_name))
        // The name is the field the dialog focuses, the other one is the description.
        app.find(app.inputs().focused(true)).text = name
        app.tap(app.text(R.string.action_create).enabled(true))
    }

    private fun runFlow() {
        app.tap(app.described(R.string.fd_run_flow))
        // Leaving the page cancels a run in progress.
        app.waitForIdle()
        app.find(app.described(R.string.fd_run_flow))
    }

    private fun assertLoggedAsSuccess(name: String) {
        app.tap(app.described(R.string.action_back))
        app.tap(app.text(R.string.nav_logs))
        app.find(app.text(name))
        app.find(app.described(R.string.log_status_success))
    }

    private fun assertKeptAfterRestart(name: String) {
        app.forceStop()
        app.launch()
        app.find(app.text(R.string.flows_title))
        app.find(app.text(name))
        assertFalse(app.isShown(app.text(R.string.onboarding_next)))
    }

    private companion object {
        const val FLOW = "Smoke test flow"
    }
}
