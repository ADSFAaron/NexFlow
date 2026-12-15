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
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * A wizard whose pages share a button ID. On the parking site the first page's "NextButton" is
 * read as a text, the second page's as a row with a title inside: two locators, one button.
 * The second wait then proved nothing — the first page's button satisfied it at once, the flow
 * tapped again before the page had changed, and the site never got past the second page.
 */
class SharedButtonPageCheckTest {
    private val chrome = "com.android.chrome"
    private val entry = listOf("輸入車號", "下一步", "繳費方式")
    private val details = listOf("停車明細", "應繳金額", "下一步")
    private val payment = listOf("請選擇", "付款方式")

    private val steps = listOf(
        RecordedStep.Start(chrome, "https://example.com/"),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "NextButton", text = "下一步"), entry),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "NextButton", childText = "下一步"), details),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "PayButton", text = "付款"), payment),
    )

    private fun waits(): List<ActionJson> {
        var n = 0
        return RecordingFlowBuilder.build(steps, "f", "x", "2026-12-15T00:00:00Z") { "id${n++}" }
            .actions.filter { it.type == "UI_WAIT" }
    }

    @Test
    fun `the second page's wait also asks for something only that page has`() {
        val second = waits()[1].policy!!.preconditions
        val page = second.filterIsInstance<UiPredicate.TargetPresent>().map { it.target.primary }
        // Its own button, and a label the entry page did not have.
        assertEquals(2, page.size, second.toString())
        val label = (page.first { (it as Locator.Node).resourceId == null } as Locator.Node).text!!.value
        assertTrue(label in details && label !in entry, label)
    }
}
