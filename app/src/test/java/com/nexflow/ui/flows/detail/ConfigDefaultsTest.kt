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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A dropdown or slider always shows some value. Whatever it shows has to be what gets saved:
 * a field left out of the config is filled in by the runtime with its own idea of the default,
 * so a step could read "On" in the editor and toggle when it ran.
 */
@RunWith(AndroidJUnit4::class)
class ConfigDefaultsTest {

    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private data class Opened(
        val name: String,
        val fields: List<ConfigField>,
        val stored: Map<String, String> = emptyMap(),
        val existing: Boolean = false,
    )

    private var current by mutableStateOf<Opened?>(null)
    private var saved: Map<String, String>? = null
    private var composed = false

    /** Opens the dialog, presses Save without touching anything, and returns what it saved. */
    private fun saveUntouched(opened: Opened): Map<String, String> {
        if (!composed) {
            composed = true
            rule.setContent {
                current?.let { spec ->
                    key(spec) {
                        ConfigDialog(
                            title = spec.name,
                            fields = spec.fields,
                            initialValues = spec.stored,
                            availableVariables = emptyList(),
                            onConfirm = { saved = it },
                            onDismiss = {},
                            onDelete = if (spec.existing) ({}) else null,
                        )
                    }
                }
            }
        }
        saved = null
        rule.runOnIdle { current = opened }
        rule.onNodeWithText(context.getString(com.nexflow.R.string.action_save))
            .performSemanticsAction(SemanticsActions.OnClick)
        rule.waitForIdle()
        return requireNotNull(saved) { "${opened.name} did not save" }
    }

    private fun everyStep(): List<Opened> =
        TriggerType.entries.map { Opened("trigger ${it.name}", it.info(context).fields) } +
            ConditionType.entries.map { Opened("condition ${it.name}", it.info(context).fields) } +
            ActionType.entries.map { Opened("action ${it.name}", it.info(context).fields) }

    @Test
    fun savingAnUntouchedNewStep_storesEveryValueItShows() {
        val missing = everyStep().flatMap { step ->
            val config = saveUntouched(step)
            step.fields.flatMap { field ->
                val keys = when (field) {
                    is ConfigField.Dropdown, is ConfigField.Slider -> listOf(field.key)
                    is ConfigField.UnitSlider -> listOf(field.key, field.unitKey)
                    else -> emptyList()
                }
                keys.filter { it !in config }.map { "${step.name}: $it" }
            }
        }
        assertEquals(emptyList<String>(), missing)
    }

    /** What a new step starts as, where the choice matters to what it does. */
    @Test
    fun newStepsStartAtWhatTheRuntimeWouldHaveDone() {
        fun action(type: ActionType) = saveUntouched(Opened(type.name, type.info(context).fields))
        fun trigger(type: TriggerType) = saveUntouched(Opened(type.name, type.info(context).fields))

        listOf(
            ActionType.WIFI_TOGGLE, ActionType.BLUETOOTH_TOGGLE,
            ActionType.DND_TOGGLE, ActionType.AIRPLANE_TOGGLE,
        ).forEach { assertEquals(it.name, "TOGGLE", action(it)["state"]) }
        assertEquals("MEDIA", action(ActionType.VOLUME_ADJUST)["stream"])
        assertEquals("50", action(ActionType.VOLUME_ADJUST)["volume_percent"])
        assertEquals("TOGGLE", action(ActionType.MEDIA_PLAY_PAUSE)["action"])
        assertEquals("MEDIUM", trigger(TriggerType.SHAKE)["sensitivity"])
        assertEquals("20", trigger(TriggerType.BATTERY)["level"])
        assertEquals("200", trigger(TriggerType.GEOFENCE)["radius_m"])
        assertEquals("PCT", action(ActionType.BRIGHTNESS_ADJUST)["brightness_unit"])
        assertEquals("50", action(ActionType.BRIGHTNESS_ADJUST)["level"])
    }

    /** An older step that never stored the unit has been running as raw 0–255 all along. */
    @Test
    fun savingAnUntouchedOldStep_keepsWhatItHasBeenDoing() {
        val config = saveUntouched(
            Opened(
                "old brightness",
                ActionType.BRIGHTNESS_ADJUST.info(context).fields,
                stored = mapOf("level" to "80"),
                existing = true,
            ),
        )

        assertEquals("80", config["level"])
        assertEquals("RAW", config["brightness_unit"])
    }
}
