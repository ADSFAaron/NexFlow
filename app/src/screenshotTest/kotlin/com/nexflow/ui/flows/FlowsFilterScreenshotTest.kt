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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.PreviewSurface
import com.nexflow.ui.common.SettingsDefaults

/**
 * The Flows page's search drawer and trigger chips, what it says when nothing matches, and a card
 * that says why a search found it. The chip labels and the reason line are the translated text.
 */
private val chips = listOf(TriggerType.TIME, TriggerType.NFC_TAG, TriggerType.WIFI, TriggerType.MANUAL)

@Composable
private fun FilterPreview(content: @Composable () -> Unit) {
    PreviewSurface(background = { SettingsDefaults.pageColor }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@PreviewTest
@LocaleThemePreviews
@Composable
fun FlowsTopBarSearching() {
    FilterPreview {
        FlowsTopBar(
            filter = FlowListFilter(
                state = FlowFilterState(remember { mutableStateOf("") }, remember { mutableStateOf<String?>(null) }),
                available = true,
                searching = true,
                chips = chips,
                matches = null,
                open = {},
                close = {},
            ),
            scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(),
            onFilterChanged = {},
        )
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun FlowSearchDrawerFilteringWithNoMatch() {
    FilterPreview {
        FlowSearchDrawer(
            query = "desk", onQueryChange = {}, chips = chips, selected = TriggerType.NFC_TAG, onSelect = {},
        )
        NoMatchingFlows(onClear = {})
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun FlowCardMatched() {
    FilterPreview {
        FlowCard(
            flow = Flow(
                id = "preview", schemaVersion = 2, name = "Arrive home", description = "Lights and music",
                author = null, icon = "Bolt", iconColor = "#FF6750A4", tags = emptyList(), enabled = true,
                createdAt = 0L, updatedAt = 0L,
                triggers = listOf(TriggerType.TIME, TriggerType.WIFI, TriggerType.NFC_TAG)
                    .map { Trigger(it.name, it, emptyMap<String, String>()) },
                triggerLogic = TriggerLogic.ANY,
                conditions = emptyList(), actions = emptyList(), variables = emptyList(),
            ),
            permissionWarning = false,
            onClick = {},
            onToggle = {},
            onRun = {},
            onWarningClick = {},
            matchReason = stringResource(R.string.act_notification_label) + " · LINE",
            firstTrigger = TriggerType.NFC_TAG,
        )
    }
}
