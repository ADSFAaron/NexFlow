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
package com.nexflow.ui.flows

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.ui.theme.NexFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Flows page's "+" menu, and the empty page's AI button.
 *
 * "Create with AI" used to be a small star in the top bar that people did not notice. It now has
 * to be where they look when they want to add a flow: in this menu, in the spot next to the "+".
 */
@RunWith(AndroidJUnit4::class)
class FlowsFabMenuTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private class Calls {
        val log = mutableListOf<String>()
        var expanded = true
    }

    private fun show(calls: Calls, expanded: Boolean = true, recording: Boolean = false) {
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                Box(Modifier.fillMaxSize()) {
                    FlowsFabMenu(
                        expanded = expanded,
                        onExpandedChange = { calls.expanded = it; calls.log += "expanded=$it" },
                        compactHeight = false,
                        recordingAvailable = recording,
                        onStore = { calls.log += "store" },
                        onImport = { calls.log += "import" },
                        onRecord = { calls.log += "record" },
                        onNewFlow = { calls.log += "new" },
                        onAi = { calls.log += "ai" },
                        modifier = Modifier.align(Alignment.BottomEnd),
                    )
                }
            }
        }
    }

    @Test
    fun `the menu offers Create with AI when it is open`() {
        show(Calls())
        rule.onNodeWithText(context.getString(R.string.flows_create_with_ai)).assertIsDisplayed()
    }

    @Test
    fun `tapping Create with AI closes the menu and opens the assistant, and nothing else`() {
        val calls = Calls()
        show(calls)
        rule.onNodeWithText(context.getString(R.string.flows_create_with_ai)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("expanded=false", "ai"), calls.log)
    }

    @Test
    fun `Create with AI is the item next to the plus, below every other item`() {
        show(Calls(), recording = true)
        fun top(id: Int) = rule.onNodeWithText(context.getString(id)).getBoundsInRoot().top
        val ai = top(R.string.flows_create_with_ai)
        // The items stack upward from the "+", so the lowest one is the nearest one.
        listOf(R.string.flows_new_flow, R.string.recording_start, R.string.settings_import_flow, R.string.store_open)
            .forEach { other ->
                assertTrue(
                    "Create with AI (top=$ai) should sit below ${context.getString(other)} (top=${top(other)})",
                    ai > top(other),
                )
            }
    }

    @Test
    fun `the other items still do what they did`() {
        val calls = Calls()
        show(calls)
        rule.onNodeWithText(context.getString(R.string.flows_new_flow)).performClick()
        rule.waitForIdle()
        assertEquals(listOf("expanded=false", "new"), calls.log)
    }

    @Test
    fun `a closed menu shows none of its items`() {
        show(Calls(), expanded = false)
        rule.onNodeWithText(context.getString(R.string.flows_create_with_ai)).assertDoesNotExist()
    }

    @Test
    fun `the empty page offers the same entry`() {
        var opened = 0
        rule.setContent {
            NexFlowTheme(dynamicColor = false) { EmptyFlowsContent(onAi = { opened++ }) }
        }
        rule.waitForIdle()
        rule.onNodeWithText(context.getString(R.string.flows_create_with_ai)).performClick()
        assertEquals(1, opened)
    }
}
