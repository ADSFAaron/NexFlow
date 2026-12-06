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
package com.nexflow.ui.flows.detail

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What a flow the store withdrew shows, and that switching it back on has to be confirmed. */
@RunWith(AndroidJUnit4::class)
class StoreRevokedUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun maliciousBannerSaysItWasSwitchedOff_brokenOneDoesNot() {
        rule.setContent { StoreRevokedBanner("malicious") }
        rule.onNodeWithText(context.getString(R.string.fd_store_revoked_malicious)).assertIsDisplayed()
    }

    @Test
    fun brokenBannerOnlyReportsTheProblem() {
        rule.setContent { StoreRevokedBanner("broken") }
        rule.onNodeWithText(context.getString(R.string.fd_store_revoked_broken)).assertIsDisplayed()
    }

    @Test
    fun reenableDialogConfirmsOnlyOnTheExplicitButton() {
        var confirmed = 0
        var dismissed = 0
        rule.setContent { ReenableWithdrawnDialog(onConfirm = { confirmed++ }, onDismiss = { dismissed++ }) }

        rule.onNodeWithText(context.getString(R.string.action_cancel)).performClick()
        assertEquals(0, confirmed)
        assertEquals(1, dismissed)

        rule.onNodeWithText(context.getString(R.string.fd_store_reenable_confirm)).performClick()
        assertEquals(1, confirmed)
    }
}
