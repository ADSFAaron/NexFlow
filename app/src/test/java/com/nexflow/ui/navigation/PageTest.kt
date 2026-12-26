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
package com.nexflow.ui.navigation

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/** The list is blue and the flow page red, each one big button, so what is tapped and what is seen can be told apart. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageTest {
    @get:Rule
    val rule = createComposeRule()

    private lateinit var nav: NavHostController
    private lateinit var back: OnBackPressedDispatcher
    private val taps = mutableListOf<String>()

    @Before
    fun setUp() {
        rule.setContent {
            nav = rememberNavController()
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            NavHost(
                navController = nav,
                startDestination = "list",
                modifier = Modifier.testTag("screen"),
                // The app's own shape: the fade is over long before the slide.
                popEnterTransition = {
                    slideInHorizontally(tween(SLIDE, easing = LinearEasing)) { -it / 4 } + fadeIn(tween(FADE, easing = LinearEasing))
                },
                popExitTransition = {
                    slideOutHorizontally(tween(SLIDE, easing = LinearEasing)) { it / 4 } + fadeOut(tween(FADE, easing = LinearEasing))
                },
            ) {
                for ((route, color) in listOf("list" to Color.Blue, "flow" to Color.Red)) {
                    page(route) {
                        Box(Modifier.fillMaxSize().background(color).testTag(route).clickable { taps += route })
                    }
                }
            }
        }
        rule.runOnIdle { nav.navigate("flow") }
        rule.waitForIdle()
    }

    private fun goBackFor(millis: Long) {
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { nav.popBackStack() }
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeByFrame()
        rule.mainClock.advanceTimeBy(millis)
    }

    private fun tapTheMiddle() {
        rule.onNodeWithTag("screen").performTouchInput {
            down(center)
            up()
        }
        rule.mainClock.advanceTimeByFrame()
    }

    @Test
    fun `a page takes taps while it is open`() {
        rule.onNodeWithTag("flow").assertIsDisplayed().performClick()
        assertEquals(listOf("flow"), taps)
    }

    @Test
    fun `a tap right after going back reaches the page underneath`() {
        goBackFor(FADE / 2L)
        tapTheMiddle()
        assertEquals(listOf("list"), taps)
    }

    @Test
    fun `a tap reaches the page underneath once the old one has faded but not gone`() {
        goBackFor(FADE + 100L)
        // Otherwise there is nothing left to be in the way.
        rule.onNodeWithTag("flow").assertExists()
        tapTheMiddle()
        assertEquals(listOf("list"), taps)
    }

    @Test
    fun `the page is still seen leaving`() {
        goBackFor(FADE / 4L)
        val middle = rule.onNodeWithTag("screen").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        assertTrue("$middle is not mostly the red page", middle.red > 0.5f && middle.red > middle.blue)
    }

    @Test
    fun `the page works again when it is opened again`() {
        goBackFor(FADE / 2L)
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        rule.runOnIdle { nav.navigate("flow") }
        rule.onNodeWithTag("flow").assertIsDisplayed().performClick()
        assertEquals(listOf("flow"), taps)
    }

    @Test
    fun `a back gesture that is let go of leaves the page working`() {
        fun swipe(progress: Float) = BackEventCompat(0f, 0f, progress, BackEventCompat.EDGE_LEFT)
        rule.runOnUiThread { back.dispatchOnBackStarted(swipe(0f)) }
        rule.waitForIdle()
        rule.runOnUiThread { back.dispatchOnBackProgressed(swipe(0.1f)) }
        rule.waitForIdle()
        // The gesture is real: the page underneath is already coming into view.
        rule.onNodeWithTag("list").assertExists()

        rule.runOnUiThread { back.dispatchOnBackCancelled() }
        rule.waitForIdle()

        assertEquals("flow", nav.currentDestination?.route)
        rule.onNodeWithTag("flow").assertIsDisplayed().performClick()
        assertEquals(listOf("flow"), taps)
    }

    @Test
    fun `a tap right after a finished back gesture reaches the page underneath`() {
        fun swipe(progress: Float) = BackEventCompat(0f, 0f, progress, BackEventCompat.EDGE_LEFT)
        rule.runOnUiThread { back.dispatchOnBackStarted(swipe(0f)) }
        rule.waitForIdle()
        rule.runOnUiThread { back.dispatchOnBackProgressed(swipe(0.3f)) }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        rule.runOnUiThread { back.onBackPressed() }
        repeat(4) { rule.mainClock.advanceTimeByFrame() }
        rule.onNodeWithTag("flow").assertExists()

        tapTheMiddle()

        assertEquals(listOf("list"), taps)
    }

    private companion object {
        const val FADE = 400
        const val SLIDE = 1_000
    }
}
