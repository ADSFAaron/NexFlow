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

import androidx.annotation.StringRes
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexflow.R
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreListing
import com.nexflow.data.store.StoreProblem
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsTopAppBar
import java.util.Locale

@Composable
fun StoreScreen(
    onBack: () -> Unit,
    onFlowClick: (slug: String) -> Unit,
    vm: StoreViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    StoreContent(state, onBack = onBack, onFlowClick = onFlowClick, onRetry = vm::refresh)
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StoreContent(
    state: StoreUiState,
    onBack: () -> Unit,
    onFlowClick: (slug: String) -> Unit,
    onRetry: () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // The app's language (per-app setting included), observed so a language change re-picks the texts.
    val locale = LocalConfiguration.current.locales[0]
    var query by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    val sections = remember(state, query, tag, locale) { StoreFilter.sections(state, query, tag, locale) }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = SettingsDefaults.pageColor,
        topBar = { SettingsTopAppBar(stringResource(R.string.store_title), scrollBehavior, onBack = onBack) },
    ) { innerPadding ->
        if (state.items.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                when {
                    state.loading -> LoadingIndicator()
                    else -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.padding(24.dp),
                    ) {
                        Text(
                            stringResource(state.problem?.let(::problemText) ?: R.string.store_empty),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                    }
                }
            }
            return@Scaffold
        }

        LazyColumn(
            contentPadding = PaddingValues(
                top = innerPadding.calculateTopPadding(),
                bottom = innerPadding.calculateBottomPadding() + 24.dp,
            ),
            modifier = Modifier.fillMaxSize(),
        ) {
            state.problem?.let { problem ->
                item(key = "problem") { ProblemNotice(problem, onRetry) }
            }
            item(key = "search") {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.store_search)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.store_clear_search))
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            if (state.tags.isNotEmpty()) {
                item(key = "tags") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    ) {
                        state.tags.forEach { t ->
                            FilterChip(
                                selected = tag == t,
                                onClick = { tag = if (tag == t) null else t },
                                label = { Text(t) },
                            )
                        }
                    }
                }
            }
            if (sections.isEmpty) {
                item(key = "no-results") {
                    Text(
                        stringResource(R.string.store_no_results),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
                    )
                }
            }
            section(R.string.store_featured.takeIf { sections.featured.isNotEmpty() }, sections.featured, "featured", locale, onFlowClick)
            section(
                R.string.store_all.takeIf { sections.featured.isNotEmpty() && sections.others.isNotEmpty() },
                sections.others,
                "all",
                locale,
                onFlowClick,
            )
        }
    }
}

private fun LazyListScope.section(
    @StringRes header: Int?,
    items: List<StoreItem>,
    keyPrefix: String,
    locale: Locale,
    onFlowClick: (String) -> Unit,
) {
    if (items.isEmpty()) return
    if (header != null) {
        item(key = "$keyPrefix-header") {
            Text(
                stringResource(header),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 32.dp, end = 32.dp, top = 16.dp, bottom = 4.dp),
            )
        }
    }
    itemsIndexed(items, key = { _, item -> "$keyPrefix-${item.entry.slug}" }) { index, item ->
        StoreRow(item, index, items.size, locale, onClick = { onFlowClick(item.entry.slug) })
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun StoreRow(item: StoreItem, index: Int, count: Int, locale: Locale, onClick: () -> Unit) {
    val text = StoreListing.text(item.entry.languages, locale)?.text
    val officialLabel = stringResource(R.string.store_official)
    SegmentedListItem(
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        colors = SettingsDefaults.itemColors(),
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .padding(top = if (index == 0) 8.dp else ListItemDefaults.SegmentedGap),
        content = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text?.title ?: item.entry.slug, modifier = Modifier.weight(1f, fill = false))
                if (item.entry.official) {
                    Icon(
                        Icons.Outlined.Verified,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp).semantics { contentDescription = officialLabel },
                    )
                }
            }
        },
        supportingContent = {
            Column {
                if (!text?.description.isNullOrBlank()) {
                    Text(text.description, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                statusText(item)?.let { (res, isWarning) ->
                    Text(
                        stringResource(res),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isWarning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }
        },
    )
}

/** The one line under a flow saying why it can't be installed, or that it already is. */
internal fun statusText(item: StoreItem): Pair<Int, Boolean>? = when {
    item.compatibility == StoreCompatibility.NOT_IN_THIS_BUILD -> R.string.store_not_in_this_build to true
    item.compatibility == StoreCompatibility.NEEDS_APP_UPDATE -> R.string.store_needs_app_update to true
    item.updateAvailable -> R.string.store_update_available to false
    item.installed -> R.string.store_installed to false
    else -> null
}

@Composable
private fun ProblemNotice(problem: StoreProblem, onRetry: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 8.dp),
    ) {
        Text(
            stringResource(R.string.store_showing_cached, stringResource(problemText(problem))),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@StringRes
internal fun problemText(problem: StoreProblem): Int = when (problem) {
    StoreProblem.OFFLINE -> R.string.store_problem_offline
    StoreProblem.HTTP_ERROR -> R.string.store_problem_http
    StoreProblem.NEEDS_APP_UPDATE -> R.string.store_problem_needs_app_update
    StoreProblem.BAD_SIGNATURE -> R.string.store_problem_signature
    StoreProblem.REPLAYED -> R.string.store_problem_replayed
    StoreProblem.TOO_LARGE, StoreProblem.BAD_CHECKSUM, StoreProblem.MALFORMED -> R.string.store_problem_malformed
}
