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
package com.nexflow.ui

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.common.PageFrame
import com.nexflow.ui.common.PageWidth
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.flows.FlowCard
import com.nexflow.ui.flows.flowCellPadding
import com.nexflow.ui.flows.flowColumns

/** An unfolded foldable, and a tablet on its side. Low densities keep the images small. */
@Preview(name = "foldable · ja", locale = "ja", device = "spec:width=673dp,height=841dp,dpi=320")
@Preview(
    name = "tablet · en dark",
    locale = "en",
    uiMode = Configuration.UI_MODE_NIGHT_YES,
    device = "spec:width=1280dp,height=800dp,dpi=240",
)
annotation class WidePreviews

private fun flow(id: String, name: String, description: String, vararg triggers: TriggerType) = Flow(
    id = id, schemaVersion = 2, name = name, description = description, author = null, icon = "Bolt",
    iconColor = "#FF6750A4", tags = emptyList(), enabled = true, createdAt = 0L, updatedAt = 0L,
    triggers = triggers.mapIndexed { index, type -> Trigger("$id-$index", type, emptyMap()) },
    triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = emptyList(), variables = emptyList(),
)

/** The Flows page's grid as it lays its cards out, without the view models behind the real one. */
@PreviewTest
@WidePreviews
@Composable
fun FlowGridWide() {
    val flows = listOf(
        flow("1", "Morning routine", "Turn on Wi-Fi and read out today's weather", TriggerType.TIME),
        flow(
            "2", "Arrive at the office and switch the phone to work mode", "Mutes personal apps",
            TriggerType.NOTIFICATION_RECEIVED, TriggerType.INCOMING_CALL,
        ),
        flow("3", "Bedtime", "", TriggerType.MANUAL),
        flow("4", "Weekly backup", "Writes the log to a file every Sunday night", TriggerType.TIME),
        flow("5", "Charging reminder", "Says so when the battery is low", TriggerType.BATTERY),
    )
    PreviewSurface(padding = 0.dp, background = { SettingsDefaults.pageColor }) {
        PageFrame(PageWidth.Grid) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = flowColumns(maxWidth, LocalDensity.current.fontScale)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    contentPadding = PaddingValues(top = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(flows) { index, flow ->
                        FlowCard(
                            flow = flow,
                            permissionWarning = index == 2,
                            onClick = {},
                            onToggle = {},
                            onRun = {},
                            onWarningClick = {},
                            modifier = Modifier.flowCellPadding(index, columns),
                        )
                    }
                }
            }
        }
    }
}
