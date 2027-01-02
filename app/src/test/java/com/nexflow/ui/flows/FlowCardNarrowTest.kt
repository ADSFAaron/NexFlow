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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.theme.NexFlowTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode

/** Half a foldable is narrow for a card: its two badges must not push Run off the row. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowCardNarrowTest {
    @get:Rule
    val rule = createComposeRule()

    private val flow = Flow(
        id = "f", schemaVersion = 2, name = "Narrow", description = "", author = null, icon = null,
        iconColor = null, tags = emptyList(), enabled = true, createdAt = 0L, updatedAt = 0L,
        triggers = listOf(
            Trigger("a", TriggerType.NOTIFICATION_RECEIVED, emptyMap()),
            Trigger("b", TriggerType.INCOMING_CALL, emptyMap()),
        ),
        triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = emptyList(), variables = emptyList(),
    )

    @Test
    fun `run stays on the card when the badges need more than the row`() {
        RuntimeEnvironment.setFontScale(1.5f)
        rule.setContent {
            NexFlowTheme(dynamicColor = false) {
                Box(Modifier.width(260.dp)) {
                    FlowCard(
                        flow = flow,
                        permissionWarning = false,
                        onClick = {},
                        onToggle = {},
                        onRun = {},
                        onWarningClick = {},
                    )
                }
            }
        }
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val run = rule.onNodeWithContentDescription(context.getString(R.string.fd_run_flow))
        run.assertIsDisplayed().assertHasClickAction().assertWidthIsAtLeast(36.dp)
        val right = run.getBoundsInRoot().right
        // At the card's end: not past it, and not left behind the badges either.
        assert(right <= 260.dp) { "Run ends at $right, past the card" }
        assert(right >= 240.dp) { "Run ends at $right, short of the card's end" }
    }
}
