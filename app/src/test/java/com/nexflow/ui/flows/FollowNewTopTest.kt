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

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The flow list is newest first. Found on a phone: a recorded flow was saved, and back on the
 * list it was nowhere to be seen — the keyed list had kept the old top card in place, so the new
 * one sat just above the screen.
 */
@RunWith(AndroidJUnit4::class)
class FollowNewTopTest {
    @get:Rule
    val rule = createComposeRule()

    private val flows = mutableStateListOf(*Array(30) { "flow $it" })
    private lateinit var state: LazyListState

    private fun show() = rule.setContent {
        state = rememberLazyListState()
        FollowNewTop(state, flows.firstOrNull())
        LazyColumn(state = state, modifier = Modifier.height(300.dp)) {
            items(flows, key = { it }) { Text(it, Modifier.height(50.dp)) }
        }
    }

    @Test
    fun `a flow added on top of a list showing the top is shown`() {
        show()
        rule.runOnIdle { flows.add(0, "recorded") }
        rule.waitForIdle()

        rule.onNodeWithText("recorded").assertIsDisplayed()
        assertEquals(0, state.firstVisibleItemIndex)
    }

    @Test
    fun `a user scrolled down the list stays where they are`() {
        show()
        rule.runOnIdle { runBlocking { state.scrollToItem(10) } }
        rule.runOnIdle { flows.add(0, "recorded") }
        rule.waitForIdle()

        assertEquals("flow 10", flows[state.firstVisibleItemIndex])
    }
}
