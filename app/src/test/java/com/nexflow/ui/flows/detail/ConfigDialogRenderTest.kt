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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Renders the real ConfigDialog for every trigger and action type selectable in
 * the Flows UI, asserting that each declared field's component actually appears.
 *
 * Runs on Robolectric rather than a device: it needs real string resources and a Compose
 * runtime but nothing a physical phone provides, so it belongs in the fast pre-merge layer
 * where a broken dialog shows up in seconds.
 *
 * Also holds the [ConfigSlider] tests: it adapts Material3's state-holding Slider to a value
 * owned by the config map, and what could go wrong in that adaptation is the slider ignoring a
 * value written by another control, keeping a stale track range after a unit switch, or not
 * reporting the user's drag back to the map.
 */
@RunWith(AndroidJUnit4::class)
class ConfigDialogRenderTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = androidx.test.platform.app.InstrumentationRegistry
        .getInstrumentation().targetContext

    private data class DialogSpec(val name: String, val title: String, val fields: List<ConfigField>)

    private fun runRenderPass(specs: List<DialogSpec>) {
        var current by mutableStateOf<DialogSpec?>(null)
        rule.setContent {
            current?.let { spec ->
                key(spec.name) {
                    ConfigDialog(
                        title = spec.title,
                        fields = spec.fields,
                        initialValues = emptyMap(),
                        availableVariables = listOf("battery"),
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }

        specs.forEach { spec ->
            rule.runOnIdle { current = spec }
            rule.waitForIdle()

            assertDisplayed(spec.name, context.getString(com.nexflow.R.string.action_save))
            assertDisplayed(spec.name, context.getString(com.nexflow.R.string.action_cancel))
            spec.fields.forEach { field -> assertFieldRendered(spec.name, field) }
        }
    }

    private fun assertFieldRendered(owner: String, field: ConfigField) {
        // Conditional fields stay hidden until the field they depend on selects them, and the
        // dialog opens here with an empty config — so nothing is expected on screen for them.
        if (!field.isVisible(emptyMap())) return
        when (field) {
            is ConfigField.AppPicker -> assertDisplayed(owner, context.getString(com.nexflow.R.string.fd_choose_app))
            is ConfigField.ShortcutPicker -> assertDisplayed(owner, context.getString(com.nexflow.R.string.fd_choose_shortcut))
            is ConfigField.InfoText -> assertDisplayed(owner, field.body)
            else -> assertDisplayed(owner, field.label)
        }
    }

    private fun assertDisplayed(owner: String, text: String) {
        val nodes = rule.onAllNodesWithText(text).fetchSemanticsNodes()
        assertTrue("[$owner] expected text \"$text\" to be rendered", nodes.isNotEmpty())
    }

    @Test
    fun everyTriggerTypeConfigDialogRenders() {
        runRenderPass(
            TriggerType.entries.map { val i = it.info(context); DialogSpec(it.name, i.label, i.fields) },
        )
    }

    @Test
    fun everyActionTypeConfigDialogRenders() {
        runRenderPass(
            ActionType.entries.map { val i = it.info(context); DialogSpec(it.name, i.label, i.fields) },
        )
    }

    @Test
    fun savePropagatesTypedValues() {
        var saved: Map<String, String>? = null
        rule.setContent {
            ConfigDialog(
                title = context.getString(com.nexflow.R.string.act_if_label),
                fields = ActionType.IF_BLOCK.info(context).fields,
                initialValues = emptyMap(),
                // Must contain "battery": Save is disabled while any {{ref}} is unknown.
                availableVariables = listOf("battery"),
                onConfirm = { saved = it },
                onDismiss = {},
            )
        }

        // IF_BLOCK now uses the structured condition builder: value A, an operator
        // dropdown (default ==), and value B. Filling A and B with the default operator
        // must serialize back to the interpreter's expression string.
        rule.onNodeWithText(context.getString(com.nexflow.R.string.cfg_condition_value_a))
            .performTextInput("{{battery}}")
        rule.onNodeWithText(context.getString(com.nexflow.R.string.cfg_condition_value_b))
            .performTextInput("20")
        rule.onNodeWithText(context.getString(com.nexflow.R.string.action_save)).performClick()
        rule.waitForIdle()

        assertEquals("{{battery}} == 20", saved?.get("expression"))
    }

    @Test
    fun saveIsBlockedWhileAVariableReferenceIsUnknown() {
        var saved: Map<String, String>? = null
        rule.setContent {
            ConfigDialog(
                title = context.getString(com.nexflow.R.string.act_if_label),
                fields = ActionType.IF_BLOCK.info(context).fields,
                initialValues = emptyMap(),
                availableVariables = listOf("battery"),
                onConfirm = { saved = it },
                onDismiss = {},
            )
        }

        rule.onNodeWithText(context.getString(com.nexflow.R.string.cfg_condition_value_a))
            .performTextInput("{{batery}}")
        rule.onNodeWithText(context.getString(com.nexflow.R.string.action_save)).performClick()
        rule.waitForIdle()

        assertNull("a typo'd {{ref}} must not be saveable", saved)
    }

    @Test
    fun saveIsBlockedWhileAGlobalVariableNameIsUndeclared() {
        var saved: Map<String, String>? = null
        rule.setContent {
            ConfigDialog(
                title = context.getString(com.nexflow.R.string.act_set_variable_label),
                fields = ActionType.SET_VARIABLE.info(context).fields,
                initialValues = emptyMap(),
                availableVariables = listOf("g:counter"),
                onConfirm = { saved = it },
                onDismiss = {},
            )
        }

        // Bare name, no {{ }} — only the undeclared-global check can catch this one.
        rule.onNodeWithText(context.getString(com.nexflow.R.string.cfg_variable_name))
            .performTextInput("g:countr")
        rule.onNodeWithText(context.getString(com.nexflow.R.string.action_save)).performClick()
        rule.waitForIdle()

        assertNull("a g: name no global declares must not be saveable", saved)
    }

    // ---- ConfigSlider ----

    private val slider get() = rule.onNodeWithTag("slider")

    @Test
    fun sliderFollowsAValueWrittenElsewhere() {
        var value by mutableFloatStateOf(10f)
        rule.setContent {
            ConfigSlider(value = value, onValueChange = {}, valueRange = 0f..100f, modifier = Modifier.testTag("slider"))
        }
        slider.assertRangeInfoEquals(ProgressBarRangeInfo(10f, 0f..100f))

        // e.g. typed into the number field beside it
        value = 75f
        rule.waitForIdle()
        slider.assertRangeInfoEquals(ProgressBarRangeInfo(75f, 0f..100f))
    }

    @Test
    fun sliderTakesTheNewRangeWhenTheUnitChanges() {
        var range by mutableStateOf(0f..3600f)
        var value by mutableFloatStateOf(1800f)
        rule.setContent {
            ConfigSlider(value = value, onValueChange = {}, valueRange = range, modifier = Modifier.testTag("slider"))
        }

        // seconds -> minutes: the unit switch resets the value to the new unit's minimum
        range = 1f..60f
        value = 1f
        rule.waitForIdle()
        slider.assertRangeInfoEquals(ProgressBarRangeInfo(1f, 1f..60f))
    }

    @Test
    fun sliderReportsTheUsersChange() {
        var reported = -1f
        var value by mutableFloatStateOf(0f)
        rule.setContent {
            ConfigSlider(
                value = value,
                onValueChange = { reported = it; value = it },
                valueRange = 0f..100f,
                modifier = Modifier.testTag("slider"),
            )
        }

        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(42f) }
        rule.waitForIdle()
        assertEquals(42f, reported, 0.01f)
        slider.assertRangeInfoEquals(ProgressBarRangeInfo(42f, 0f..100f))
    }
}
