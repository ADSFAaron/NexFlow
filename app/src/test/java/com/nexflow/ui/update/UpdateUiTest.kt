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
package com.nexflow.ui.update

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.ui.theme.NexFlowTheme
import com.nexflow.update.UpdateInfo
import com.nexflow.update.UpdateState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What the banner and the About page's "Updates" rows say, and what tapping them does. */
@RunWith(AndroidJUnit4::class)
class UpdateUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private val github = UpdateInfo("1.9.1", "1.9.1", "https://example.test/releases/v1.9.1")
    private val play = UpdateInfo("42", null, "market://details?id=x", "https://play.example/x")

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    // ---- banner ----

    @Test
    fun bannerNamesTheVersionAndHasTwoWaysOut() {
        var updated = 0
        var skipped = 0
        rule.setContent {
            NexFlowTheme(dynamicColor = false) { UpdateAvailableBanner(github, { updated++ }, { skipped++ }) }
        }

        rule.onNodeWithText(text(R.string.about_update_available, "1.9.1")).assertIsDisplayed()

        rule.onNodeWithText(text(R.string.update_skip)).performClick()
        assertEquals(0, updated)
        assertEquals(1, skipped)

        rule.onNodeWithText(text(R.string.update_action)).performClick()
        assertEquals(1, updated)
    }

    /** Google Play only says that something newer exists, not what it is called. */
    @Test
    fun bannerWithoutAVersionNumberSaysItIsOnGooglePlay() {
        rule.setContent {
            NexFlowTheme(dynamicColor = false) { UpdateAvailableBanner(play, {}, {}) }
        }

        rule.onNodeWithText(text(R.string.about_update_available_play)).assertIsDisplayed()
    }

    // ---- About page group ----

    private class Calls {
        var checked = 0
        val opened = mutableListOf<UpdateInfo>()
        val auto = mutableListOf<Boolean>()
    }

    private fun group(
        state: UpdateState,
        calls: Calls = Calls(),
        managed: Boolean = false,
        configurable: Boolean = true,
        auto: Boolean = true,
    ) = rule.setContent {
        NexFlowTheme(dynamicColor = false) {
            UpdateSettingsGroup(
                state = state,
                managedExternally = managed,
                autoCheckConfigurable = configurable,
                autoCheckEnabled = auto,
                onCheck = { calls.checked++ },
                onOpen = { calls.opened += it },
                onAutoCheckChange = { calls.auto += it },
            )
        }
    }

    @Test
    fun beforeAnyCheckTheRowInvitesATapAndTheTapChecks() {
        val calls = Calls()
        group(UpdateState.Idle, calls)

        rule.onNodeWithText(text(R.string.about_update_idle)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.about_update_check)).performClick()

        assertEquals(1, calls.checked)
    }

    @Test
    fun whileCheckingTheRowSaysSoAndATapDoesNotCheckAgain() {
        val calls = Calls()
        group(UpdateState.Checking, calls)

        rule.onNodeWithText(text(R.string.about_update_checking)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.about_update_check)).performClick()

        assertEquals(0, calls.checked)
    }

    @Test
    fun withANewVersionTheRowNamesItAndTheTapOpensIt() {
        val calls = Calls()
        group(UpdateState.Available(github), calls)

        rule.onNodeWithText(text(R.string.about_update_available, "1.9.1")).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.about_update_check)).performClick()

        assertEquals(listOf(github), calls.opened)
        assertEquals(0, calls.checked)
    }

    @Test
    fun aFailureIsSaidOutLoud() {
        group(UpdateState.Failed)

        rule.onNodeWithText(text(R.string.about_update_failed)).assertIsDisplayed()
    }

    @Test
    fun whenObtainiumHandlesUpdatesTheRowSaysSo() {
        group(UpdateState.Idle, managed = true)

        rule.onNodeWithText(text(R.string.about_update_managed)).assertIsDisplayed()
    }

    @Test
    fun theAutomaticSwitchIsOnlyThereWhenTheUserMayDecideAndItReportsTheNewValue() {
        val calls = Calls()
        group(UpdateState.Idle, calls, configurable = true, auto = true)

        rule.onNodeWithText(text(R.string.about_update_auto)).performClick()

        assertEquals(listOf(false), calls.auto)
    }

    @Test
    fun noSwitchWhenTheCheckIsNotTheUsersToSwitch() {
        group(UpdateState.Idle, configurable = false)

        rule.onNodeWithText(text(R.string.about_update_check)).assertIsDisplayed()
        rule.onAllNodesWithText(text(R.string.about_update_auto)).assertCountEquals(0)
    }
}
