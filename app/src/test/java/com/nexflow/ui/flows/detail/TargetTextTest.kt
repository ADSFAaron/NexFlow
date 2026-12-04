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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.flowschema.RecordedNode
import com.nexflow.core.flowschema.RecordedStep
import com.nexflow.core.flowschema.RecordingFlowBuilder
import com.nexflow.data.toDomain
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The step list reads a recorded flow in words. Built from a real recording, so every kind of
 * target the recorder produces — a label, a row by its title, a status fallback, a switch by its
 * row — has a reading, and a wait says what it waits for instead of "Wait for screen".
 */
@RunWith(AndroidJUnit4::class)
class TargetTextTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val settings = "com.android.settings"
    private var n = 0

    private val flow by lazy {
        RecordingFlowBuilder.build(
            listOf(
                RecordedStep.Start(settings),
                RecordedStep.Tap(settings, RecordedNode(className = "android.widget.LinearLayout", childText = "Network")),
                RecordedStep.Tap(settings, RecordedNode(className = "android.widget.LinearLayout", childText = "HomeWifi", status = "Connected")),
                RecordedStep.SetChecked(
                    settings,
                    RecordedNode(resourceId = "android:id/switch_widget", className = "android.widget.Switch", rowLabel = "Use hotspot"),
                    checked = true,
                ),
                RecordedStep.SetText(settings, RecordedNode(resourceId = "$settings:id/name", hint = "Name"), "Pixel"),
            ),
            "00000000-0000-4000-8000-000000000000", "r", "2026-12-04T00:00:00Z", "1.8.0",
        ) { "00000000-0000-4000-8000-%012d".format(++n) }.toDomain()
    }

    private fun lines() = flow.actions.sortedBy { it.order }.map { it.type to TargetText.step(context, it) }

    @Test
    fun `every recorded step reads as what it looks for`() {
        assertEquals(
            listOf(
                ActionType.OPEN_APP to null,
                ActionType.UI_WAIT to "Wait for “Network” to appear",
                ActionType.UI_TAP to "“Network”",
                ActionType.UI_WAIT to "Wait for “HomeWifi” to appear; if not found, starting with “Connected”",
                ActionType.UI_TAP to "“HomeWifi”; if not found, starting with “Connected”",
                ActionType.UI_WAIT to "Wait for the control in the row with “Use hotspot” to appear",
                ActionType.UI_SET_CHECKED to "the control in the row with “Use hotspot” → On",
                ActionType.UI_WAIT to "Wait for ID name to appear",
                ActionType.UI_SET_TEXT to "ID name ← {{name}}",
            ),
            lines(),
        )
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `the wait reads naturally in Chinese`() {
        assertEquals("等待「Network」出現", lines()[1].second)
        assertEquals("等待「HomeWifi」出現；找不到時改找開頭為「Connected」", lines()[3].second)
        assertEquals("「HomeWifi」；找不到時改找開頭為「Connected」", lines()[4].second)
    }
}
