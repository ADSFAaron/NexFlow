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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** When the Flows page's search box is there, what it lists, and when it forgets what was typed. */
@RunWith(AndroidJUnit4::class)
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

    /** The filter as the page wires it, over a list of names. */
    @Composable
    private fun Page() {
        NexFlowTheme(dynamicColor = false) {
            val filter = rememberFlowListFilter(flows, rememberFlowSearchIndex(flows))
            Column {
                if (filter.barVisible) {
                    FlowFilterBar(
                        query = filter.state.query,
                        onQueryChange = { filter.state.query = it },
                        chips = filter.chips,
                        selected = filter.state.type,
                        onSelect = { filter.state.type = it },
                        onSearchFocus = filter.onSearchFocus,
                    )
                }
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
    private val nfcChip get() = rule.onNodeWithText(context.getString(R.string.trg_nfc_label))

    private fun change(to: List<Flow>) {
        flows = to
        rule.waitForIdle()
    }

    private fun assertListed(name: String) = rule.onNodeWithText(name).assertIsDisplayed()

    private fun assertNotListed(name: String) = rule.onNodeWithText(name).assertDoesNotExist()

    @Test
    fun `there is no search box for five flows and there is one for six`() {
        show(six.take(5))
        searchBox.assertDoesNotExist()

        change(six)
        searchBox.assertIsDisplayed()
    }

    @Test
    fun `a chip narrows the list and pressing it again brings everything back`() {
        show(six)

        nfcChip.performClick()
        assertListed("Lights on")
        assertNotListed("Flow 1")

        nfcChip.performClick()
        assertListed("Flow 1")
    }

    @Test
    fun `typing finds a flow by its trigger and by an action`() {
        show(six + flow("bt", "Car", actions = listOf(ActionType.BLUETOOTH_TOGGLE)))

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
        searchBox.performTextInput("nothing like it")

        rule.onNodeWithText(context.getString(R.string.store_no_results)).assertIsDisplayed()
        rule.onNodeWithText(context.getString(R.string.flows_clear_filter)).performClick()

        assertListed("Flow 1")
    }

    @Test
    fun `back clears the filter`() {
        show(six)
        nfcChip.performClick()
        assertNotListed("Flow 1")

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }

        assertListed("Flow 1")
    }

    @Test
    fun `the box stays when a filtered list is deleted down to five flows`() {
        show(six)
        nfcChip.performClick()

        change(six.dropLast(1))

        searchBox.assertIsDisplayed()
    }

    @Test
    fun `the box stays under the person typing in it`() {
        show(six)
        searchBox.performClick()

        change(six.dropLast(1))

        searchBox.assertIsDisplayed()
    }

    @Test
    fun `a new flow that the filter would hide clears it`() {
        show(six)
        nfcChip.performClick()

        change(listOf(flow("new", "Just made")) + six)

        assertListed("Just made")
        assertListed("Flow 1")
    }

    @Test
    fun `a new flow that the filter shows leaves it alone`() {
        show(six)
        nfcChip.performClick()

        change(listOf(flow("new", "Just made", TriggerType.NFC_TAG)) + six)

        assertListed("Just made")
        assertNotListed("Flow 1")
    }

    @Test
    fun `editing a flow and undoing a delete leave the filter alone`() {
        show(six)
        nfcChip.performClick()

        change(six.map { if (it.id == "1") it.copy(name = "Renamed") else it })
        assertNotListed("Renamed")

        change(six.filterNot { it.id == "2" })
        change(six)
        assertNotListed("Flow 2")
    }

    @Test
    fun `the filter is still there after the page is restored`() {
        flows = six
        val tester = StateRestorationTester(rule)
        tester.setContent { Page() }
        nfcChip.performClick()

        tester.emulateSavedInstanceStateRestore()

        assertListed("Lights on")
        assertNotListed("Flow 1")
    }

    @Test
    fun `a new flow is brought into view below the search box`() {
        val state = LazyListState()
        var items by mutableStateOf((1..20).map { "item $it" })
        rule.setContent {
            FollowNewTop(state, items.first(), itemsAbove = 1)
            LazyColumn(state = state, modifier = Modifier.height(200.dp)) {
                item(key = "search") { Text("search box", Modifier.height(64.dp)) }
                items(items, key = { it }) { Text(it, Modifier.height(64.dp)) }
            }
        }
        // Scrolled so that the first flow is at the top, the search box just out of sight.
        rule.runOnIdle { state.requestScrollToItem(1) }
        rule.waitForIdle()

        items = listOf("new") + items
        rule.waitForIdle()

        rule.onNodeWithText("new").assertIsDisplayed()
    }
}
