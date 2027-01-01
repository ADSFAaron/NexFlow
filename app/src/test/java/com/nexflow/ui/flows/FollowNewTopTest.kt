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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FollowNewTopTest {
    @get:Rule
    val rule = createComposeRule()

    private val state = LazyGridState()
    private var items by mutableStateOf(List(30) { "item $it" })

    private fun show(columns: Int) = rule.setContent {
        FollowNewTop(state, items.firstOrNull())
        LazyVerticalGrid(columns = GridCells.Fixed(columns), state = state, modifier = Modifier.height(100.dp)) {
            items(items, key = { it }) { Text(it, Modifier.height(24.dp)) }
        }
    }

    private fun addOnTop() {
        rule.runOnIdle { items = listOf("new") + items }
        rule.waitForIdle()
    }

    @Test
    fun `a new first item is shown in one column`() {
        show(columns = 1)
        addOnTop()
        rule.onNodeWithText("new").assertIsDisplayed()
        assertEquals(0, state.firstVisibleItemIndex)
    }

    @Test
    fun `a new first item is shown in two columns`() {
        show(columns = 2)
        addOnTop()
        rule.onNodeWithText("new").assertIsDisplayed()
        assertEquals(0, state.firstVisibleItemIndex)
    }

    @Test
    fun `someone further down stays where they are`() {
        show(columns = 2)
        rule.runOnIdle { state.requestScrollToItem(12) }
        rule.waitForIdle()
        addOnTop()
        rule.onNodeWithText("item 12").assertIsDisplayed()
    }
}
