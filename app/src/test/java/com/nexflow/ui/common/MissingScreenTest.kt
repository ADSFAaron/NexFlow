/*
 * Copyright 2027 NexFlow Contributors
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

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.ui.onboarding.OnboardingScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowToast

/** Some devices ship without a settings page, and starting a screen nothing answers throws. */
@RunWith(AndroidJUnit4::class)
class MissingScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `a device without the notification access page is told so instead of crashing`() {
        rule.setContent { OnboardingScreen(onFinished = {}) }
        repeat(2) { rule.onNodeWithText(app.getString(R.string.onboarding_next)).performClick() }
        rule.waitForIdle()
        shadowOf(app).checkActivities(true)

        // The second "Enable" is notification access; the first opens the accessibility disclosure.
        rule.onAllNodesWithText(app.getString(R.string.action_enable))[1].performScrollTo().performClick()
        rule.waitForIdle()

        assertEquals(app.getString(R.string.nothing_can_open), ShadowToast.getTextOfLatestToast())
    }
}
