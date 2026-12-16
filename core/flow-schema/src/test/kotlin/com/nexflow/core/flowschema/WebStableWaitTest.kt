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
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/** A web page's wait asks for its target to hold still a little longer than a native screen's. */
class WebStableWaitTest {
    private fun waits(pkg: String): List<ActionJson> {
        var n = 0
        val steps = listOf(
            RecordedStep.Start(pkg, null),
            RecordedStep.Tap(pkg, RecordedNode(resourceId = "NextButton", text = "Next")),
            RecordedStep.SetText(pkg, RecordedNode(resourceId = "Plate", className = "android.widget.EditText"), "x"),
        )
        return RecordingFlowBuilder.build(steps, "f", "x", "2026-12-15T00:00:00Z") { "id${n++}" }
            .actions.filter { it.type == "UI_WAIT" }
    }

    @Test
    fun `every wait before a step in the browser holds for the web stability window`() {
        val stable = waits("com.android.chrome").map { it.policy!!.stableMs }
        assertEquals(listOf(RecordingFlowBuilder.WEB_STABLE_MS, RecordingFlowBuilder.WEB_STABLE_MS), stable)
    }

    @Test
    fun `a native app keeps the engine's own window`() {
        for (wait in waits("com.example.app")) assertNull(wait.policy!!.stableMs)
    }
}
