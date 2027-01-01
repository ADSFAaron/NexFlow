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

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.common.FlowSearch
import com.nexflow.ui.common.flowSearchIndex
import com.nexflow.ui.common.rememberFlowSearchIndex
import com.nexflow.ui.theme.NexFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** When the Flows page can be searched, what it lists, and when it forgets what was typed. */
@RunWith(AndroidJUnit4::class)
// Tall enough for the large title, the drawer and the list at once.
@Config(qualifiers = "w400dp-h900dp")
class FlowsFilterTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val context get() = rule.activity

    private fun flow(
        id: String,
        name: String = "Flow $id",
        trigger: TriggerType = TriggerType.MANUAL,
        actions: List<ActionType> = emptyList(),
    ) = Flow(
        id = id, schemaVersion = 2, name = name, description = "", author = null, tags = emptyList(),
        enabled = true, createdAt = 0L, updatedAt = 0L,
        triggers = listOf(Trigger("$id-t", trigger, emptyMap<String, String>())),
        triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = actions.mapIndexed { i, type -> Action("$id-a$i", type, emptyMap<String, String>(), i, true) },
        variables = emptyList(),
    )

    /** Six flows, one of them started by a tag. */
    private val six = listOf(flow("tag", "Lights on", TriggerType.NFC_TAG)) + (1..5).map { flow("$it") }

    private var flows by mutableStateOf(emptyList<Flow>())

    /** The search as the page wires it: the real title bar, over a list of names. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun Page() {
        NexFlowTheme(dynamicColor = false) {
            val filter = rememberFlowListFilter(flows, rememberFlowSearchIndex(flows))
            Column {
                FlowsTopBar(
                    filter = filter,
                    scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(),
                    onFilterChanged = {},
                )
                val shown = filter.matches?.map { it.flow } ?: flows
                if (shown.isEmpty()) NoMatchingFlows(onClear = filter.state::clear)
                shown.forEach { Text(it.name, Modifier.height(24.dp)) }
            }
        }
    }

    private fun show(initial: List<Flow>) {
        flows = initial
        rule.setContent { Page() }
    }

    private val searchBox get() = rule.onNode(hasSetTextAction())
    private val searchButton get() = rule.onNodeWithContentDescription(context.getString(R.string.store_search))
    private val nfcChip get() = rule.onNodeWithText(context.getString(R.string.trg_nfc_label))

    private fun toggleSearch() {
        searchButton.performClick()
        rule.waitForIdle()
    }

    private fun pressBack() {
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    private fun change(to: List<Flow>) {
        flows = to
        rule.waitForIdle()
    }

    private fun assertListed(name: String) = rule.onNodeWithText(name).assertIsDisplayed()

    private fun assertNotListed(name: String) = rule.onNodeWithText(name).assertDoesNotExist()

    @Test
    fun `there is no way to search five flows and there is one for six`() {
        show(six.take(5))
        searchButton.assertDoesNotExist()

        change(six)
        searchButton.assertIsDisplayed()
    }

    @Test
    fun `the box and the chips are only there once asked for, and the keyboard waits`() {
        show(six)
        searchBox.assertDoesNotExist()
        nfcChip.assertDoesNotExist()
        searchButton.assertIsOff()

        toggleSearch()

        searchButton.assertIsOn()
        searchBox.assertIsDisplayed()
        searchBox.assertIsNotFocused()
        nfcChip.assertIsDisplayed()
    }

    @Test
    fun `the page's title stays while searching`() {
        show(six)

        toggleSearch()

        // The large title is composed twice, once per size.
        rule.onAllNodesWithText(context.getString(R.string.flows_title)).onFirst().assertExists()
    }

    @Test
    fun `a chip narrows the list, puts the keyboard away and pressing it again brings everything back`() {
        show(six)
        toggleSearch()
        searchBox.performClick()
        searchBox.assertIsFocused()

        nfcChip.performClick()
        assertListed("Lights on")
        assertNotListed("Flow 1")
        searchBox.assertIsNotFocused()

        nfcChip.performClick()
        assertListed("Flow 1")
    }

    @Test
    fun `typing finds a flow by its trigger and by an action`() {
        show(six + flow("bt", "Car", actions = listOf(ActionType.BLUETOOTH_TOGGLE)))
        toggleSearch()

        searchBox.performTextInput("nfc")
        assertListed("Lights on")
        assertNotListed("Car")

        searchBox.performTextClearance()
        searchBox.performTextInput("bluetooth")
        assertListed("Car")
        assertNotListed("Lights on")
    }

    @Test
    fun `the steps that only close a block do not find a flow`() {
        val index = flowSearchIndex(
            context,
            listOf(flow("a", actions = listOf(ActionType.IF_BLOCK, ActionType.ELSE_BLOCK, ActionType.END_IF))),
            emptyMap(),
        )

        assertEquals(emptyList<String>(), FlowSearch.filter(index, context.getString(R.string.act_else_label), null).map { it.flow.id })
        assertEquals(listOf("a"), FlowSearch.filter(index, context.getString(R.string.act_if_label), null).map { it.flow.id })
    }

    @Test
    fun `nothing matching says so and offers to clear`() {
        show(six)
        toggleSearch()
        searchBox.performTextInput("nothing like it")

        rule.onNodeWithText(context.getString(R.string.store_no_results)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.flows_clear_filter)).performClick()

        assertListed("Flow 1")
        searchBox.assertIsDisplayed()
    }

    @Test
    fun `back closes the search and forgets what was filtered`() {
        show(six)
        toggleSearch()
        nfcChip.performClick()

        pressBack()

        searchBox.assertDoesNotExist()
        assertListed("Flow 1")
        toggleSearch()
        assertListed("Flow 1")
    }

    @Test
    fun `back closes a search nothing was typed into`() {
        show(six)
        toggleSearch()

        pressBack()

        searchBox.assertDoesNotExist()
        assertFalse(rule.activity.isFinishing)
    }

    @Test
    fun `the search button closes it again and forgets what was filtered`() {
        show(six)
        toggleSearch()
        nfcChip.performClick()

        toggleSearch()

        searchBox.assertDoesNotExist()
        searchButton.assertIsOff()
        assertListed("Flow 1")
    }

    @Test
    fun `an open search and its button stay when the list is deleted down to five flows`() {
        show(six)
        toggleSearch()

        change(six.dropLast(1))

        searchBox.assertIsDisplayed()
        searchButton.assertIsDisplayed()
    }

    @Test
    fun `a new flow that the filter would hide clears it`() {
        show(six)
        toggleSearch()
        nfcChip.performClick()

        change(listOf(flow("new", "Just made")) + six)

        assertListed("Just made")
        assertListed("Flow 1")
        searchBox.assertIsDisplayed()
    }

    @Test
    fun `a new flow that the filter shows leaves it alone`() {
        show(six)
        toggleSearch()
        nfcChip.performClick()

        change(listOf(flow("new", "Just made", TriggerType.NFC_TAG)) + six)

        searchBox.assertIsDisplayed()
        assertListed("Just made")
        assertNotListed("Flow 1")
    }

    @Test
    fun `editing a flow and undoing a delete leave the filter alone`() {
        show(six)
        toggleSearch()
        nfcChip.performClick()

        change(six.map { if (it.id == "1") it.copy(name = "Renamed") else it })
        assertNotListed("Renamed")

        change(six.filterNot { it.id == "2" })
        change(six)
        assertNotListed("Flow 2")
    }

    @Test
    fun `coming back to the page finds the search as it was`() {
        flows = six
        val tester = StateRestorationTester(rule)
        tester.setContent { Page() }
        toggleSearch()
        searchBox.performTextInput("lights")

        tester.emulateSavedInstanceStateRestore()
        rule.waitForIdle()

        searchButton.assertIsOn()
        assertListed("Lights on")
        assertNotListed("Flow 1")
    }

    @Test
    fun `a filter coming on or going off shows the top of the list`() {
        val listState = LazyGridState()
        var filtering by mutableStateOf(false)
        rule.setContent {
            TopOnFilterChange(listState, filtering)
            LazyVerticalGrid(columns = GridCells.Fixed(2), state = listState, modifier = Modifier.height(100.dp)) {
                items(30) { Text("$it", Modifier.height(24.dp)) }
            }
        }

        fun scrollAway() {
            rule.runOnIdle { listState.requestScrollToItem(10) }
            rule.waitForIdle()
        }

        scrollAway()
        assertEquals(10, listState.firstVisibleItemIndex)

        filtering = true
        rule.waitForIdle()
        assertEquals(0, listState.firstVisibleItemIndex)

        scrollAway()
        filtering = false
        rule.waitForIdle()
        assertEquals(0, listState.firstVisibleItemIndex)
    }
}
