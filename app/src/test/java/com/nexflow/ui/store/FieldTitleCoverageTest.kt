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
package com.nexflow.ui.store

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.FieldPolicy
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Every personal value the editors can write is shown under a name the editor gave it. The wizard
 * is where an author decides what to do with each one, so a card titled with a bare key ("Lat",
 * "Tap shortcut uri") is a value they cannot place. A new personal key the editor shows no name
 * for fails here, instead of reaching the screen unnamed.
 */
@RunWith(AndroidJUnit4::class)
class FieldTitleCoverageTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Every key a field can write: its own, and the extra ones a picker fills in. */
    private fun keysWritten(field: ConfigField): List<String> = buildList {
        add(field.key)
        when (field) {
            is ConfigField.ShortcutPicker -> { add(field.labelKey); add(field.packageKey) }
            is ConfigField.ScreenCoordinatePicker -> listOfNotNull(field.xKey, field.yKey, field.endXKey, field.endYKey).forEach(::add)
            is ConfigField.CurrentLocationButton -> { add(field.latKey); add(field.lngKey) }
            else -> Unit
        }
    }

    private fun unnamed(kind: String, type: String, fields: List<ConfigField>): List<String> =
        fields.flatMap(::keysWritten).distinct().filter(FieldPolicy::isPersonal).mapNotNull { key ->
            val candidate = StoreExport.Candidate(kind, "i", key, "v", type, secretByDefault = false)
            val title = fieldTitle(context, candidate)
            "$kind $type · $key → \"$title\"".takeIf { title.field == StoreExport.defaultLabel(key) }
        }

    @Test
    fun `no personal value of any trigger, condition or action is left under its bare key`() {
        val bare = TriggerType.entries.flatMap { unnamed("trigger", it.name, it.info(context).fields) } +
            ConditionType.entries.flatMap { unnamed("condition", it.name, it.info(context).fields) } +
            ActionType.entries.flatMap { unnamed("action", it.name, it.info(context).fields) }

        assertTrue("these would be shown as bare keys:\n" + bare.joinToString("\n"), bare.isEmpty())
    }

    @Test
    fun `the check looks at something, since the editors do write personal values`() {
        val count = ActionType.entries.sumOf { type ->
            type.info(context).fields.flatMap(::keysWritten).count(FieldPolicy::isPersonal)
        }

        assertTrue("found $count", count > 5)
    }
}
