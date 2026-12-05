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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.BuildConfig
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.store.FlowStoreClient
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreIndexLoad
import com.nexflow.data.store.StoreListing
import com.nexflow.data.store.StoreProblem
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One store flow as this phone sees it. */
data class StoreItem(
    val entry: StoreIndex.Entry,
    val compatibility: StoreCompatibility,
    /** Highest store version among the copies installed here, or null if none is. */
    val installedVersion: Int?,
) {
    val installed: Boolean get() = installedVersion != null
    val updateAvailable: Boolean get() = installedVersion != null && installedVersion < entry.version
}

data class StoreUiState(
    val loading: Boolean = true,
    val items: List<StoreItem> = emptyList(),
    val featured: List<String> = emptyList(),
    /** Why the list may be missing or out of date; null when it is fresh. */
    val problem: StoreProblem? = null,
) {
    /** Every tag in the store, for the filter chips. */
    val tags: List<String> get() = items.flatMap { it.entry.tags }.distinct().sorted()
}

@HiltViewModel
class StoreViewModel internal constructor(
    private val client: FlowStoreClient,
    installDao: StoreInstallDao,
    private val appVersion: String,
    private val flavor: String,
) : ViewModel() {
    @Inject constructor(client: FlowStoreClient, installDao: StoreInstallDao) :
        this(client, installDao, BuildConfig.VERSION_NAME, BuildConfig.FLAVOR)

    private val load = MutableStateFlow<StoreIndexLoad?>(null)
    private val loading = MutableStateFlow(true)

    val state: StateFlow<StoreUiState> = combine(load, installDao.observeAll(), loading) { load, installs, loading ->
        val installed = installs.groupBy { it.slug }.mapValues { (_, copies) -> copies.maxOf { it.version } }
        val index = load?.index
        StoreUiState(
            loading = loading,
            items = index?.flows.orEmpty().map {
                StoreItem(it, StoreListing.compatibility(it, appVersion, flavor), installed[it.slug])
            },
            featured = index?.featured.orEmpty(),
            problem = load?.problem,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), StoreUiState())

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            loading.value = true
            try {
                load.value = client.loadIndex()
            } finally {
                loading.value = false
            }
        }
    }
}
