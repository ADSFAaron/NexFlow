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

import com.nexflow.R
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.hasGuardedUiSteps
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.saveRunAnswers
import com.nexflow.data.store.StoreCleanup
import com.nexflow.data.toFlowJson
import com.nexflow.permissions.FlowPermissionChecker
import com.nexflow.permissions.PermissionReminder
import com.nexflow.permissions.PermissionSetup
import com.nexflow.permissions.PermissionSetupManager
import com.nexflow.permissions.PermissionSetupResult
import com.nexflow.service.FlowEngine
import com.nexflow.service.RunningFlow
import dagger.hilt.android.lifecycle.HiltViewModel
import java.util.UUID
import javax.inject.Inject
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
import kotlinx.coroutines.launch

@HiltViewModel
class FlowsViewModel @Inject constructor(
    private val repository: FlowRepository,
    private val flowEngine: FlowEngine,
    private val permissionChecker: FlowPermissionChecker,
    private val storeCleanup: StoreCleanup,
) : ViewModel() {

    /** Flows installed from the store: deleting one may offer to delete the variables it created. */
    val storeFlowIds: StateFlow<Set<String>> = storeCleanup.installedFlowIds
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    suspend fun ownedVariables(flowId: String): List<GlobalVariable> = storeCleanup.ownedVariables(flowId)

    // Install records of flows deleted a moment ago, for the Undo that follows.
    private val deletedInstalls = mutableMapOf<String, StoreInstallEntity>()

    /** Null until the database has answered — one query, shared by [flows] and [loaded]. */
    private val source: StateFlow<List<Flow>?> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val flows: StateFlow<List<Flow>> = source.map { it.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /**
     * False until the flows have been read. Without it the empty list the page starts from
     * showed "No flows yet" for a beat on every launch, before the real list replaced it.
     */
    val loaded: StateFlow<Boolean> = source.map { it != null }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * The flows executing right now, straight from the engine — so a run started by a trigger,
     * a swipe, the widget or another process lights the same indicator as one started by
     * tapping Run. Oldest first, which is the order the status popup lists them in.
     */
    val runningFlows: StateFlow<List<RunningFlow>> = flowEngine.runningFlows

    private val _navigateToFlow = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val navigateToFlow: SharedFlow<String> = _navigateToFlow.asSharedFlow()

    private val _permissionReminder = MutableSharedFlow<PermissionReminder>(extraBufferCapacity = 1)
    val permissionReminder: SharedFlow<PermissionReminder> = _permissionReminder.asSharedFlow()

    // Guided wizard state machine, shared implementation with the flow detail screen.
    private val setupManager = PermissionSetupManager(repository, permissionChecker)
    val permissionSetup: StateFlow<PermissionSetup?> = setupManager.setup
    val setupComplete: SharedFlow<PermissionSetupResult> = setupManager.complete

    // Bumped whenever the screen resumes so the warning set is recomputed: the user may have
    // granted (or revoked) a permission in system Settings while the app was backgrounded.
    private val _permissionRefresh = MutableStateFlow(0)

    /**
     * Ids of flows that are enabled but still missing a required permission — so the user can see
     * at a glance that an "on" flow is not actually able to run. Recomputed on every flow-list
     * change and on each [refreshPermissionWarnings] (screen resume).
     */
    val flowsMissingPermissions: StateFlow<Set<String>> =
        combine(flows, _permissionRefresh) { list, _ ->
            list.filter { it.enabled && permissionChecker.missingPermissions(it).isNotEmpty() }
                .map { it.id }
                .toSet()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    fun refreshPermissionWarnings() {
        _permissionRefresh.value++
    }

    /** Re-open the permission guidance dialog for a specific flow (tapping the warning chip). */
    fun showMissingPermissions(id: String) {
        viewModelScope.launch { remindIfMissingPermissions(id, autoEnable = false) }
    }

    /** Start the guided setup for a flow (from the reminder dialog's primary button). */
    fun beginPermissionSetup(id: String, autoEnable: Boolean) {
        viewModelScope.launch { setupManager.begin(id, autoEnable) }
    }

    /** Advance the wizard after a grant step; safe to call on every ON_RESUME. */
    fun advancePermissionSetup() {
        viewModelScope.launch { setupManager.advance() }
    }

    fun markPermissionAttempted(permissions: List<String>) = setupManager.markAttempted(permissions)

    fun skipCurrentPermission() {
        viewModelScope.launch { setupManager.skip() }
    }

    fun cancelPermissionSetup() = setupManager.cancel()

    fun toggleEnabled(id: String, enabled: Boolean) {
        viewModelScope.launch {
            // Block enabling while required permissions are missing — otherwise the engine would
            // immediately subscribe the trigger (e.g. GeofencingClient.addGeofences) and a
            // missing-permission SecurityException would crash the app. Guide the user to grant
            // first; the DB stays disabled so the Switch reverts to off. Disabling is never blocked.
            if (enabled) {
                // A flow the store withdrew as unsafe is switched on from its own page, where
                // the banner says why and the user has to confirm.
                if (storeCleanup.isWithdrawnAsUnsafe(id)) {
                    _navigateToFlow.emit(id)
                    return@launch
                }
                val flow = repository.getById(id) ?: return@launch
                val missing = permissionChecker.missingPermissions(flow)
                if (missing.isNotEmpty()) {
                    // Enable path: once the guided setup grants everything, turn the flow on.
                    _permissionReminder.emit(PermissionReminder(id, flow.name, missing, autoEnableOnComplete = true))
                    return@launch
                }
            }
            repository.setEnabled(id, enabled)
        }
    }

    /** @param variables store-created globals to delete with it (see [ownedVariables]). */
    fun deleteFlow(id: String, variables: List<GlobalVariable> = emptyList()) {
        viewModelScope.launch {
            storeCleanup.recordOf(id)?.let { deletedInstalls[id] = it }
            repository.delete(id)
            storeCleanup.delete(variables)
        }
    }

    /** Re-saves a flow captured before [deleteFlow] — the undo path of the delete snackbar. */
    fun restoreFlow(flow: Flow, variables: List<GlobalVariable> = emptyList()) {
        viewModelScope.launch {
            repository.save(flow)
            storeCleanup.restore(variables)
            deletedInstalls.remove(flow.id)?.let { storeCleanup.restoreRecord(it) }
        }
    }

    /**
     * Emits when a run was held back by the flow's own conditions, so the list can correct the
     * "running…" snackbar it has already shown.
     */
    private val _runSkipped = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /** The message for a run that did not do what it says. */
    val runSkipped: SharedFlow<Int> = _runSkipped.asSharedFlow()

    /**
     * @param answers values for the flow's asked-for variables, saved before the run starts.
     * @param triggerVariables what was typed into the share sheet, for a flow that takes a share.
     */
    fun runFlow(
        id: String,
        answers: Map<String, String> = emptyMap(),
        triggerVariables: Map<String, String> = emptyMap(),
    ) {
        viewModelScope.launch {
            repository.saveRunAnswers(id, answers)
            // If something is missing, guide the user to grant it rather than running a flow
            // that would silently no-op (or throw). Otherwise run it now.
            if (!remindIfMissingPermissions(id, autoEnable = false)) {
                if (repository.getById(id)?.hasGuardedUiSteps == true) {
                    flowEngine.requestUserRun(id, triggerVariables = triggerVariables)
                } else {
                    var notDone = false
                    val status = flowEngine.runNow(id, triggerVariables, onStepsNotDone = { notDone = true })
                    if (status == ExecutionStatus.SKIPPED) {
                        _runSkipped.tryEmit(if (notDone) R.string.fd_run_incomplete else R.string.fd_flow_skipped)
                    }
                }
            }
        }
    }

    /** @return true if a reminder was shown (permissions missing), false if all granted. */
    private suspend fun remindIfMissingPermissions(id: String, autoEnable: Boolean): Boolean {
        val flow = repository.getById(id) ?: return false
        val missing = permissionChecker.missingPermissions(flow)
        if (missing.isEmpty()) return false
        _permissionReminder.emit(PermissionReminder(id, flow.name, missing, autoEnable))
        return true
    }

    fun createFlow(name: String, description: String) {
        viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val now = System.currentTimeMillis()
            val draft =
                Flow(
                    id = id,
                    schemaVersion = FlowSerializer.CURRENT_SCHEMA_VERSION,
                    name = name,
                    description = description,
                    author = null,
                    tags = emptyList(),
                    enabled = true,
                    createdAt = now,
                    updatedAt = now,
                    triggers = listOf(
                        Trigger(
                            id = UUID.randomUUID().toString(),
                            type = TriggerType.MANUAL,
                            config = emptyMap(),
                        ),
                    ),
                    triggerLogic = TriggerLogic.ANY,
                    conditions = emptyList(),
                    actions = emptyList(),
                    variables = emptyList(),
                )
            val requirements = FlowCatalog.bundled.requirementsFor(draft.toFlowJson())
            repository.save(draft.copy(metadata = FlowMetadata(requirements, FlowExecution())))
            _navigateToFlow.emit(id)
        }
    }
}
