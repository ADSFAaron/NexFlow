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
    fun aNewFlowRunsIsLoggedAndSurvivesARestart() = app.journey {
        app.firstRun()
        app.createFlow(FLOW)
        app.runFlow()
        app.assertLoggedAsSuccess(FLOW)
        assertKeptAfterRestart(FLOW)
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
