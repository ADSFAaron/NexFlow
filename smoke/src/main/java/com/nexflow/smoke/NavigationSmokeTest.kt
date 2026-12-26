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

import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Tapping before the last page has finished leaving. The page on its way out used to take the tap: "+"
 * on the flow list opened the share sheet of the flow just left. The rules are PageTest's; this is the
 * shrunk build with its own pages and animations.
 *
 * The taps go to places noted down beforehand, in slow motion. Looking for the button first would wait
 * until the old page is gone, and then these tests pass whether the app is right or not.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class NavigationSmokeTest {

    private val app = AppUnderTest()

    @Test
    fun addWorksRightAfterTheBackButton() = app.journey {
        val add = createFlow()
        app.openFlow(FLOW)
        val back = app.center(app.described(R.string.action_back))
        assertAddWorksAfter(add) { app.tapAt(back) }
    }

    @Test
    fun addWorksRightAfterTheBackGesture() = app.journey {
        val add = createFlow()
        app.openFlow(FLOW)
        assertAddWorksAfter(add) { app.goBackBySystem() }
    }

    @Test
    fun addWorksRightAfterRunningThroughTheTabs() = app.journey {
        val add = createFlow()
        val tabs = listOf(R.string.nav_logs, R.string.nav_settings, R.string.nav_flows).map { app.center(app.text(it)) }
        app.openFlow(FLOW)
        assertAddWorksAfter(add) {
            app.goBackBySystem()
            repeat(2) {
                for (tab in tabs) {
                    Thread.sleep(BETWEEN_TABS_MS)
                    app.tapAt(tab)
                }
            }
        }
    }

    /** Ends on the flow list. Returns where its "+" is. */
    private fun createFlow(): Point {
        app.firstRun()
        app.createFlow(FLOW)
        app.leavePage()
        return app.center(app.described(R.string.flows_open_actions))
    }

    /** Starts on the flow's page, which [leave] leaves for the flow list. */
    private fun assertAddWorksAfter(add: Point, leave: () -> Unit) {
        for ((round, wait) in WAITS_MS.withIndex()) {
            if (round > 0) app.openFlow(FLOW)
            app.inSlowMotion {
                leave()
                Thread.sleep(wait)
                app.tapAt(add)
            }
            app.find(app.text(R.string.flows_new_flow))
            app.tap(app.described(R.string.flows_close_menu))
            app.find(app.described(R.string.flows_open_actions))
        }
    }

    private companion object {
        const val FLOW = "Navigation flow"

        /**
         * In slow motion. The flow list slides in as the old page slides out: before the first of these
         * its "+" is not yet where it will be, and well after the last the old page is gone.
         */
        val WAITS_MS = listOf(1_500L, 1_800L, 2_100L)
        const val BETWEEN_TABS_MS = 100L
    }
}
