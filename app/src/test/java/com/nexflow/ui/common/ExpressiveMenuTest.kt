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
package com.nexflow.ui.common

import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.ui.theme.NexFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The expressive menus ([NexMenu], [NexExposedMenu]) are built from a list of rows instead of
 * free-form items, so what these pin down is the contract callers lean on: every row shows, a tap
 * reaches the row that was tapped, a disabled row is inert, and in a pick-one menu exactly the
 * current value reads as selected.
 */
@RunWith(AndroidJUnit4::class)
class ExpressiveMenuTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun aClosedMenuShowsNothing() {
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                NexMenu(expanded = false, onDismissRequest = {}, items = listOf(NexMenuItem("Copy", {})))
            }
        }

        rule.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test
    fun anOpenMenuShowsEveryRowAndATapReachesOnlyThatRow() {
        val tapped = mutableListOf<String>()
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                NexMenu(
                    expanded = true,
                    onDismissRequest = {},
                    items = listOf("Copy", "Edit", "Share").map { name -> NexMenuItem(name, { tapped += name }) },
                )
            }
        }

        listOf("Copy", "Edit", "Share").forEach { rule.onNodeWithText(it).assertIsDisplayed() }

        rule.onNodeWithText("Edit").performClick()
        assertEquals(listOf("Edit"), tapped)
    }

    @Test
    fun aDisabledRowIsInert() {
        var tapped = 0
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                NexMenu(
                    expanded = true,
                    onDismissRequest = {},
                    items = listOf(NexMenuItem("Copy", { tapped++ }, enabled = false)),
                )
            }
        }

        rule.onNodeWithText("Copy").performClick()
        assertEquals(0, tapped)
    }

    @Test
    fun aPickOneMenuMarksOnlyTheCurrentValueAndFollowsIt() {
        var current by mutableStateOf("b")
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                NexMenu(
                    expanded = true,
                    onDismissRequest = {},
                    items = listOf("a", "b", "c").map { name ->
                        NexMenuItem(name, { current = name }, selected = name == current)
                    },
                )
            }
        }

        rule.onNodeWithText("a").assertIsNotSelected()
        rule.onNodeWithText("b").assertIsSelected()
        rule.onNodeWithText("c").assertIsNotSelected()

        rule.onNodeWithText("c").performClick()
        rule.waitForIdle()

        assertEquals("c", current)
        rule.onNodeWithText("b").assertIsNotSelected()
        rule.onNodeWithText("c").assertIsSelected()
    }

    @Test
    fun theExposedMenuListsTheOptionsAndMarksTheCurrentOne() {
        var current by mutableStateOf("==")
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                ExposedDropdownMenuBox(expanded = true, onExpandedChange = {}) {
                    Text("anchor")
                    NexExposedMenu(
                        expanded = true,
                        onDismissRequest = {},
                        items = listOf("==", "!=", "<").map { op ->
                            NexMenuItem(op, { current = op }, selected = op == current)
                        },
                    )
                }
            }
        }

        rule.onNodeWithText("==").assertIsSelected()
        rule.onNodeWithText("!=").assertIsNotSelected()

        // Semantic click, not a pointer one: the exposed popup is sized against the anchor's
        // position and the keyboard, so under Robolectric's small window the row can sit outside
        // the pixels a pointer event would hit.
        rule.onNodeWithText("<").performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()

        assertEquals("<", current)
        rule.onNodeWithText("<").assertIsSelected()
        rule.onNodeWithText("==").assertIsNotSelected()
    }
}
