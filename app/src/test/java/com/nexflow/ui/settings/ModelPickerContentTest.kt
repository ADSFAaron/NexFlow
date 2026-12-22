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
package com.nexflow.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.ai.ModelOption
import com.nexflow.ui.settings.AiSettingsViewModel.ModelsState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The model sheet's one box: it searches the list, and it is also how a model that is not in the
 * list gets typed in (there used to be a second, identical-looking box for that).
 */
@RunWith(AndroidJUnit4::class)
class ModelPickerContentTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val picked = mutableListOf<String>()
    private var retries = 0

    private val models = listOf(
        ModelOption("gpt-6-luna"),
        ModelOption("gpt-6.3-astra"),
        ModelOption("claude-sonnet-5-5", name = "Claude Sonnet 5.5"),
    )

    private fun show(state: ModelsState = ModelsState.Loaded(models), selected: String? = null) {
        rule.setContent {
            var query by remember { mutableStateOf("") }
            ModelPickerContent(
                state = state,
                query = query,
                onQueryChange = { query = it },
                selectedModel = selected,
                onPick = { picked += it },
                onRetry = { retries++ },
            )
        }
    }

    private fun typeInBox(text: String) {
        rule.onNode(hasSetTextAction()).performTextInput(text)
    }

    private fun useTyped(name: String) = context.getString(R.string.settings_ai_model_use_typed, name)

    @Test
    fun `there is one box, and the list is under it`() {
        show()

        rule.onNodeWithText(context.getString(R.string.settings_ai_model_search)).assertIsDisplayed()
        rule.onNodeWithText("gpt-6-luna").assertIsDisplayed()
        // The sheet no longer repeats the name of the settings row it was opened from.
        assertEquals(0, rule.onAllNodesWithTextCount(context.getString(R.string.settings_ai_model)))
    }

    @Test
    fun `typing filters the list as you go`() {
        show()

        typeInBox("sonnet")

        rule.onNodeWithText("Claude Sonnet 5.5").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTextCount("gpt-6-luna"))
    }

    @Test
    fun `a name that is not in the list is offered, and picking it hands back what was typed`() {
        show()

        typeInBox("  my-own-model ")

        rule.onNodeWithText(useTyped("my-own-model")).performClick()
        assertEquals(listOf("my-own-model"), picked)
    }

    @Test
    fun `nothing is offered while the box is empty`() {
        show()

        assertEquals(0, rule.onAllNodesWithTextCount(useTyped("")))
    }

    @Test
    fun `the full id of a listed model is not offered twice, whatever its case`() {
        show()

        typeInBox("GPT-6-LUNA")

        rule.onNodeWithText("gpt-6-luna").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTextCount(useTyped("GPT-6-LUNA")))
    }

    @Test
    fun `a failed list still lets a name be typed, and offers a retry`() {
        show(ModelsState.Error("HTTP 401"))

        rule.onNodeWithText(context.getString(R.string.settings_ai_model_load_failed), substring = true)
            .assertIsDisplayed()
        typeInBox("gpt-6-luna")
        rule.onNodeWithText(useTyped("gpt-6-luna")).performClick()
        assertEquals(listOf("gpt-6-luna"), picked)

        rule.onNodeWithText(context.getString(R.string.action_retry)).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `the box is there while the list loads`() {
        show(ModelsState.Loading)

        rule.onNodeWithText(context.getString(R.string.settings_ai_model_search)).assertIsDisplayed()
    }

    @Test
    fun `picking a listed model hands back its id`() {
        show()

        rule.onNodeWithText("Claude Sonnet 5.5").performClick()

        assertEquals(listOf("claude-sonnet-5-5"), picked)
    }

    private fun androidx.compose.ui.test.junit4.ComposeContentTestRule.onAllNodesWithTextCount(text: String): Int =
        onAllNodesWithText(text).fetchSemanticsNodes().size
}
