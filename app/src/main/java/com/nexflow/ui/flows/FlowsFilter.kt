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

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.common.FlowMatch
import com.nexflow.ui.common.FlowSearch
import com.nexflow.ui.common.FlowSearchEntry
import com.nexflow.ui.common.NexSearchField
import com.nexflow.ui.common.SEARCH_MIN_FLOWS
import com.nexflow.ui.common.SettingsBackButton
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.flows.detail.config.info

/** What the Flows page is narrowed to. */
internal class FlowFilterState(query: MutableState<String>, typeName: MutableState<String?>) {
    var query by query
    private var typeName by typeName

    var type: TriggerType?
        get() = TriggerType.entries.find { it.name == typeName }
        set(value) {
            typeName = value?.name
        }

    val active: Boolean get() = query.isNotBlank() || type != null

    fun clear() {
        query = ""
        type = null
    }
}

/**
 * The search as the page uses it.
 *
 * @param available whether there are enough flows for a search button.
 * @param searching whether the search bar has taken the top bar's place.
 * @param focusRequested true from [open] until the box has taken the focus: the keyboard comes up
 *   for somebody who just pressed the button, not for somebody coming back to the page.
 * @param matches the flows to list, or null while nothing is filtered: the page then shows the
 *   list it has.
 */
internal class FlowListFilter(
    val state: FlowFilterState,
    val available: Boolean,
    val searching: Boolean,
    val chips: List<TriggerType>,
    val matches: List<FlowMatch>?,
    val focusRequested: Boolean,
    val onFocusTaken: () -> Unit,
    val open: () -> Unit,
    val close: () -> Unit,
)

/**
 * The search's state and rules. It is kept while the page is away (another tab, a flow's own
 * page, a rotation) and is gone when the app is opened afresh.
 *
 * Back closes the search before it leaves the app. A screen with its own reason to handle back
 * first must declare its handler after this.
 */
@Composable
internal fun rememberFlowListFilter(flows: List<Flow>, index: List<FlowSearchEntry>): FlowListFilter {
    val query = rememberSaveable { mutableStateOf("") }
    val typeName = rememberSaveable { mutableStateOf<String?>(null) }
    val state = remember(query, typeName) { FlowFilterState(query, typeName) }
    var opened by rememberSaveable { mutableStateOf(false) }
    var focusRequested by remember { mutableStateOf(false) }
    // With no flows the page is the empty state, which has its own top bar.
    val searching = opened && flows.isNotEmpty()
    val close = {
        opened = false
        focusRequested = false
        state.clear()
    }

    val matches = remember(index, state.query, state.type) {
        if (state.active) FlowSearch.filter(index, state.query, state.type) else null
    }

    // A flow that was just created, imported or recorded must not be hidden by what was typed
    // before it existed: that reads as "it was not saved". An undone delete is not new.
    var seen by rememberSaveable { mutableStateOf<List<String>?>(null) }
    val ids = flows.map { it.id }
    LaunchedEffect(ids) {
        // Empty is also what the page starts from before the flows have been read.
        if (ids.isEmpty()) return@LaunchedEffect
        val before = seen
        val added = if (before == null) emptyList() else ids - before.toSet()
        // Grows only, so a deleted flow that comes back is still a known one.
        seen = ArrayList((before.orEmpty() + ids).distinct())
        if (added.isEmpty() || !state.active) return@LaunchedEffect
        val shown = FlowSearch.filter(index, state.query, state.type).mapTo(mutableSetOf()) { it.flow.id }
        if (!shown.containsAll(added)) close()
    }

    BackHandler(enabled = searching) { close() }

    return FlowListFilter(
        state = state,
        available = flows.size >= SEARCH_MIN_FLOWS,
        searching = searching,
        chips = FlowSearch.triggerChips(flows, state.type),
        matches = matches,
        focusRequested = focusRequested,
        onFocusTaken = { focusRequested = false },
        open = {
            opened = true
            focusRequested = true
        },
        close = close,
    )
}

/**
 * What the top bar becomes while searching: back, the box and, under them, one chip per trigger
 * type the user's flows use. It stays put while the results scroll.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlowSearchTopBar(
    query: String,
    onQueryChange: (String) -> Unit,
    chips: List<TriggerType>,
    selected: TriggerType?,
    onSelect: (TriggerType?) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequested: Boolean = false,
    onFocusTaken: () -> Unit = {},
) {
    val context = LocalContext.current
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    LaunchedEffect(focusRequested) {
        if (focusRequested) {
            focusRequester.requestFocus()
            onFocusTaken()
        }
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(SettingsDefaults.pageColor)
            .windowInsetsPadding(TopAppBarDefaults.windowInsets),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 4.dp),
        ) {
            SettingsBackButton(onClose)
            NexSearchField(
                query = query,
                onQueryChange = onQueryChange,
                placeholder = stringResource(R.string.store_search),
                focusRequester = focusRequester,
                modifier = Modifier.weight(1f),
            )
        }
        if (chips.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                chips.forEach { type ->
                    val info = remember(type, context) { type.info(context) }
                    val isSelected = type == selected
                    FilterChip(
                        selected = isSelected,
                        onClick = {
                            // Picking a chip is choosing from what is shown: the keyboard goes.
                            focusManager.clearFocus()
                            onSelect(if (isSelected) null else type)
                        },
                        label = { Text(info.label) },
                        // The check takes the icon's place, so selecting does not move the chips.
                        leadingIcon = {
                            Icon(
                                if (isSelected) Icons.Filled.Check else info.icon,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun NoMatchingFlows(onClear: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(
            stringResource(R.string.store_no_results),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        TextButton(onClick = onClear) { Text(stringResource(R.string.flows_clear_filter)) }
    }
}
