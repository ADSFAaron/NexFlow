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

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.BuildConfig
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.store.FlowStoreClient
import com.nexflow.data.store.StoreBundleLoad
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreInstallError
import com.nexflow.data.store.StoreInstaller
import com.nexflow.data.store.StoreListing
import com.nexflow.data.store.StoreProblem
import com.nexflow.data.store.StoreUpdater
import com.nexflow.data.toDomain
import com.nexflow.permissions.FlowPermissionChecker
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

/** One installed copy of this flow that is behind the store's version. */
data class CopyUpdate(
    val flowId: String,
    val name: String,
    val installedVersion: Int,
    /** Setup fields the new version added; the user answers them before updating. */
    val newFields: List<SetupField>,
)

/** What the last update attempt came to. */
sealed interface UpdateNotice {
    /** @param disabledForChange the new version does something differently, so the flow was switched off. */
    data class Updated(val version: Int, val disabledForChange: Boolean) : UpdateNotice

    /** The user changed this copy; it was left alone and they choose what to do. */
    data class Modified(val flowId: String) : UpdateNotice
    data class Failed(val error: StoreInstallError) : UpdateNotice
}

/** Everything the detail page shows. Null fields are still loading or failed (see [problem]). */
data class StoreDetailState(
    val loading: Boolean = true,
    val entry: StoreIndex.Entry? = null,
    val compatibility: StoreCompatibility = StoreCompatibility.OK,
    val meta: StoreMeta? = null,
    val flow: FlowJson? = null,
    /** The bundle is authentic but in a format this build cannot run. */
    val unreadable: Boolean = false,
    val problem: StoreProblem? = null,
    /** Permissions and apps the flow needs that this phone has not granted or installed. */
    val missingPermissions: List<String> = emptyList(),
    /** Setup id → what the user entered so far. */
    val setupValues: Map<String, String> = emptyMap(),
    val installing: Boolean = false,
    val installError: StoreInstallError? = null,
    /** The copy being updated right now. */
    val updating: String? = null,
    val notice: UpdateNotice? = null,
) {
    val canInstall: Boolean
        get() = runsHere && !installing && blank(meta?.setup.orEmpty()) == 0

    /** This phone can run the store's version: as true for a copy already installed as for a new one. */
    private val runsHere: Boolean get() = meta != null && flow != null && compatibility == StoreCompatibility.OK

    /** How many of [fields] still need an answer. */
    fun blank(fields: List<SetupField>): Int = fields.count { it.required && setupValues[it.id].isNullOrBlank() }

    fun canUpdate(copy: CopyUpdate): Boolean = runsHere && updating == null && blank(copy.newFields) == 0
}

@HiltViewModel
class StoreDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val client: FlowStoreClient,
    private val installer: StoreInstaller,
    private val updater: StoreUpdater,
    private val permissions: FlowPermissionChecker,
    private val installDao: StoreInstallDao,
    flows: FlowRepository,
) : ViewModel() {
    val slug: String = checkNotNull(savedStateHandle[ARG_SLUG])

    private val _state = MutableStateFlow(StoreDetailState())
    val state: StateFlow<StoreDetailState> = _state.asStateFlow()

    /** How many copies of this flow are already on the phone; installing another asks first. */
    val installedCopies: StateFlow<Int> = installDao.observeAll()
        .map { all -> all.count { it.slug == slug } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    /** Copies of this flow older than the store's version, once the store's page has loaded. */
    val updates: StateFlow<List<CopyUpdate>> = combine(installDao.observeAll(), flows.observeAll(), _state) { installs, all, st ->
        val entry = st.entry
        val meta = st.meta
        if (entry == null || meta == null) emptyList() else installs
            .filter { it.slug == slug && it.version < entry.version }
            .map { i ->
                CopyUpdate(i.flowId, all.find { it.id == i.flowId }?.name ?: slug, i.version, StoreUpdater.newFields(i, meta))
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _installed = MutableSharedFlow<String>(extraBufferCapacity = 1)
    /** The new flow's id, once installed: the screen opens it. */
    val installed: SharedFlow<String> = _installed.asSharedFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _state.update { it.copy(loading = true, problem = null) }
            val index = client.loadIndex()
            val entry = index.index?.flows?.find { it.slug == slug }
            if (entry == null) {
                _state.update { it.copy(loading = false, problem = index.problem ?: StoreProblem.MALFORMED) }
                return@launch
            }
            val compatibility = StoreListing.compatibility(entry, BuildConfig.VERSION_NAME, BuildConfig.FLAVOR)
            _state.update { it.copy(entry = entry, compatibility = compatibility) }
            when (val bundle = client.loadBundle(entry)) {
                is StoreBundleLoad.Ready -> _state.update {
                    it.copy(
                        loading = false,
                        meta = bundle.meta,
                        flow = bundle.flow,
                        missingPermissions = runCatching { permissions.missingPermissions(bundle.flow.toDomain()) }
                            .getOrDefault(emptyList()).map { p -> p.label },
                    )
                }
                StoreBundleLoad.Unreadable -> _state.update { it.copy(loading = false, unreadable = true) }
                is StoreBundleLoad.Failed -> _state.update { it.copy(loading = false, problem = bundle.problem) }
            }
        }
    }

    fun setSetupValue(id: String, value: String) {
        _state.update { it.copy(setupValues = it.setupValues + (id to value), installError = null) }
    }

    /** @param locale the app's language, which picks the title and description the new flow is named with. */
    fun install(locale: Locale) {
        val current = _state.value
        val meta = current.meta ?: return
        val flow = current.flow ?: return
        if (!current.canInstall) return
        viewModelScope.launch {
            _state.update { it.copy(installing = true, installError = null) }
            when (val result = installer.install(meta, flow, current.setupValues, StoreListing.text(meta.languages, locale)?.text)) {
                is StoreInstaller.Result.Installed -> {
                    _state.update { it.copy(installing = false) }
                    _installed.tryEmit(result.flowId)
                }
                is StoreInstaller.Result.Refused -> _state.update { it.copy(installing = false, installError = result.error) }
            }
        }
    }

    /** Updates one copy in place. A copy the user changed is not touched; see [UpdateNotice.Modified]. */
    fun update(flowId: String, locale: Locale) {
        val current = _state.value
        val meta = current.meta ?: return
        val flow = current.flow ?: return
        val copy = updates.value.find { it.flowId == flowId } ?: return
        if (!current.canUpdate(copy)) return
        viewModelScope.launch {
            _state.update { it.copy(updating = flowId, notice = null) }
            val answers = current.setupValues.filterKeys { id -> copy.newFields.any { it.id == id } }
            val notice = when (val r = updater.update(flowId, meta, flow, answers, StoreListing.text(meta.languages, locale)?.text)) {
                is StoreUpdater.UpdateResult.Updated -> UpdateNotice.Updated(meta.version, r.disabledForChange)
                StoreUpdater.UpdateResult.Modified -> UpdateNotice.Modified(flowId)
                is StoreUpdater.UpdateResult.Refused -> UpdateNotice.Failed(r.error)
                StoreUpdater.UpdateResult.NotInstalled -> null
            }
            _state.update { it.copy(updating = null, notice = notice) }
        }
    }

    /** For a copy the user changed: installs the new version as a separate copy, with the old copy's answers. */
    fun installAsNewCopy(flowId: String, locale: Locale) {
        val current = _state.value
        val meta = current.meta ?: return
        val flow = current.flow ?: return
        viewModelScope.launch {
            val old = installDao.find(flowId)?.let { StoreUpdater.setupValuesOf(it) }.orEmpty()
            _state.update { it.copy(updating = flowId, notice = null) }
            when (val r = installer.install(meta, flow, old + current.setupValues, StoreListing.text(meta.languages, locale)?.text)) {
                is StoreInstaller.Result.Installed -> {
                    _state.update { it.copy(updating = null) }
                    _installed.tryEmit(r.flowId)
                }
                is StoreInstaller.Result.Refused ->
                    _state.update { it.copy(updating = null, notice = UpdateNotice.Failed(r.error)) }
            }
        }
    }

    fun dismissNotice() = _state.update { it.copy(notice = null) }

    companion object {
        const val ARG_SLUG = "slug"
    }
}
