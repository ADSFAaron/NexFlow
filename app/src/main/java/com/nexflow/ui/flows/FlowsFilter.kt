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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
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
 * The filter as the page uses it.
 *
 * @param barVisible whether there is a search box at all.
 * @param matches the flows to list, or null while nothing is filtered: the page then shows the
 *   list it has.
 */
internal class FlowListFilter(
    val state: FlowFilterState,
    val barVisible: Boolean,
    val chips: List<TriggerType>,
    val matches: List<FlowMatch>?,
    val onSearchFocus: (Boolean) -> Unit,
)

/**
 * The filter's state and rules. It is kept while the page is away (another tab, a flow's own
 * page, a rotation) and is gone when the app is opened afresh.
 *
 * Back clears an active filter before it leaves the app. A screen with its own reason to handle
 * back first must declare its handler after this.
 */
@Composable
internal fun rememberFlowListFilter(flows: List<Flow>, index: List<FlowSearchEntry>): FlowListFilter {
    val query = rememberSaveable { mutableStateOf("") }
    val typeName = rememberSaveable { mutableStateOf<String?>(null) }
    val state = remember(query, typeName) { FlowFilterState(query, typeName) }
    var focused by remember { mutableStateOf(false) }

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
        if (!shown.containsAll(added)) state.clear()
    }

    BackHandler(enabled = state.active && flows.isNotEmpty()) { state.clear() }

    return FlowListFilter(
        state = state,
        // Kept while in use: deleting down to five flows must not take away the only way to
        // clear the filter, nor the box somebody is typing in.
        barVisible = flows.size >= SEARCH_MIN_FLOWS || state.active || focused,
        chips = FlowSearch.triggerChips(flows, state.type),
        matches = matches,
        onSearchFocus = { focused = it },
    )
}

/** The search box and, under it, one chip per trigger type the user's flows use. */
@Composable
internal fun FlowFilterBar(
    query: String,
    onQueryChange: (String) -> Unit,
    chips: List<TriggerType>,
    selected: TriggerType?,
    onSelect: (TriggerType?) -> Unit,
    modifier: Modifier = Modifier,
    onSearchFocus: (Boolean) -> Unit = {},
) {
    val context = LocalContext.current
    Column(modifier = modifier) {
        NexSearchField(
            query = query,
            onQueryChange = onQueryChange,
            placeholder = stringResource(R.string.store_search),
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .onFocusChanged { onSearchFocus(it.hasFocus) },
        )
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
                        onClick = { onSelect(if (isSelected) null else type) },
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
