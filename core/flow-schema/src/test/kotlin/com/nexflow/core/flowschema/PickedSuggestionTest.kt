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
package com.nexflow.core.flowschema

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PickedSuggestionTest {
    private val chrome = "com.android.chrome"
    private val plate = RecordedNode(resourceId = "PlateNumber", className = "android.widget.EditText")
    private val suggestion = RecordedNode(text = "ABC-1234")

    private fun steps(tap: RecordedStep = RecordedStep.Tap(chrome, suggestion)) = mutableListOf<RecordedStep>(
        RecordedStep.Start(chrome, "https://example.com/"),
        RecordedStep.SetText(chrome, plate, "", listOf("輸入車號")),
        tap,
    )

    @Test
    fun `choosing an autofill suggestion leaves one step holding what the field ended up as`() {
        val recorded = steps()
        assertTrue(PickedSuggestion.merge(recorded, lastTapAt = 1_000, chrome, plate, "ABC-1234", at = 1_200))
        assertEquals(
            listOf(
                RecordedStep.Start(chrome, "https://example.com/"),
                RecordedStep.SetText(chrome, plate, "ABC-1234", listOf("輸入車號")),
            ),
            recorded,
        )
    }

    @Test
    fun `the built flow has one variable and no tap on the suggestion`() {
        val recorded = steps()
        PickedSuggestion.merge(recorded, 1_000, chrome, plate, "ABC-1234", 1_200)
        var n = 0
        val flow = RecordingFlowBuilder.build(recorded, "f", "x", "2026-12-15T00:00:00Z") { "id${n++}" }
        assertEquals(listOf("PlateNumber"), flow.variables.map { it.name })
        assertEquals(listOf("OPEN_URL", "UI_WAIT", "UI_SET_TEXT"), flow.actions.map { it.type })
    }

    @Test
    fun `the label seen at the pick is kept when the field's step had none`() {
        val recorded = steps()
        val labelled = plate.copy(hint = "車牌號碼")
        PickedSuggestion.merge(recorded, 1_000, chrome, labelled, "ABC-1234", 1_200)
        assertEquals("車牌號碼", (recorded.last() as RecordedStep.SetText).node.hint)
    }

    @Test
    fun `a text change long after the tap is not a pick`() {
        val recorded = steps()
        assertFalse(PickedSuggestion.merge(recorded, 1_000, chrome, plate, "x", at = 1_000 + PickedSuggestion.WINDOW_MS))
        assertEquals(3, recorded.size)
    }

    @Test
    fun `another field, another app, or a tap not right after a field is not a pick`() {
        assertFalse(PickedSuggestion.merge(steps(), 1_000, chrome, RecordedNode(resourceId = "Mobile"), "x", 1_100))
        assertFalse(PickedSuggestion.merge(steps(), 1_000, "com.example", plate, "x", 1_100))
        val noField = mutableListOf<RecordedStep>(
            RecordedStep.Start(chrome, null),
            RecordedStep.Tap(chrome, RecordedNode(text = "下一步")),
        )
        assertFalse(PickedSuggestion.merge(noField, 1_000, chrome, plate, "x", 1_100))
        val endsInField = mutableListOf<RecordedStep>(RecordedStep.SetText(chrome, plate, "a"))
        assertFalse(PickedSuggestion.merge(endsInField, 1_000, chrome, plate, "x", 1_100))
    }
}
