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

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.theme.NexFlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Choosing a flow for a widget or the Quick Settings tile when there are many of them. */
@RunWith(AndroidJUnit4::class)
class FlowPickerPageTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun flow(id: String, name: String, trigger: TriggerType = TriggerType.MANUAL) = Flow(
        id = id, schemaVersion = 2, name = name, description = "", author = null, tags = emptyList(),
        enabled = true, createdAt = 0L, updatedAt = 0L,
        triggers = listOf(Trigger("$id-t", trigger, emptyMap<String, String>())),
        triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(), actions = emptyList(), variables = emptyList(),
    )

    private val flows = (1..5).map { flow("$it", "Flow $it") } + flow("tag", "Lights on", TriggerType.NFC_TAG)
    private var picked: Flow? = null

    private fun show(flows: List<Flow>) = rule.setContent {
        NexFlowTheme(dynamicColor = false) {
            FlowPickerPage(flows = flows, selectedId = null, onPick = { picked = it }, onBack = {})
        }
    }

    @Test
    fun `a short list has no search box`() {
        show(flows.take(5))

        rule.onNode(hasSetTextAction()).assertDoesNotExist()
    }

    @Test
    fun `searching narrows the list and tapping picks that flow`() {
        show(flows)

        rule.onNode(hasSetTextAction()).performTextInput("nfc")
        rule.onNodeWithText("Flow 1").assertDoesNotExist()
        rule.onNodeWithText("Lights on").performClick()

        assertEquals("tag", picked?.id)
    }

    @Test
    fun `the box is still there after scrolling to the end of the list`() {
        show((1..30).map { flow("$it", "Flow $it") })

        rule.onNode(hasScrollToIndexAction()).performScrollToIndex(29)

        rule.onNodeWithText("Flow 30").assertIsDisplayed()
        rule.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    fun `nothing matching says so`() {
        show(flows)

        rule.onNode(hasSetTextAction()).performTextInput("nothing like it")

        rule.onNodeWithText(context.getString(R.string.store_no_results)).assertIsDisplayed()
    }
}
