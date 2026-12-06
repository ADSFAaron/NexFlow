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
package com.nexflow.ui.flows.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.permissions.FlowPermissionChecker
import com.nexflow.permissions.PermissionReminder
import com.nexflow.permissions.PermissionSetup
import com.nexflow.permissions.PermissionSetupManager
import com.nexflow.permissions.PermissionSetupResult
import com.nexflow.data.FlowAssetStore
import com.nexflow.data.bindRecordedTarget
import com.nexflow.data.bindUiTap
import com.nexflow.data.retargetWait
import com.nexflow.data.applyTypedActionEdit
import com.nexflow.data.store.SecretMask
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.store.StoreRevocationChecker
import com.nexflow.data.store.StoreSecrets
import com.nexflow.data.store.StoreUpdater
import com.nexflow.data.toFlowJson
import com.nexflow.data.validateV2Edit
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.GlobalVariableJson
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.service.FlowEngine
import com.nexflow.service.RunningFlow
import com.nexflow.core.automation.execution.RunDebugOptions
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.shortcut.ShortcutSyncManager
import com.nexflow.trigger.OnceTrigger
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import com.nexflow.data.saveRunAnswers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import javax.inject.Inject

@HiltViewModel
class FlowDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: FlowRepository,
    private val globalVariableRepository: GlobalVariableRepository,
    private val flowEngine: FlowEngine,
    private val permissionChecker: FlowPermissionChecker,
    private val shortcutSyncManager: ShortcutSyncManager,
    private val assetStore: FlowAssetStore? = null,
    private val storeSecrets: StoreSecrets? = null,
    private val storeUpdater: StoreUpdater? = null,
    storeInstalls: StoreInstallDao? = null,
) : ViewModel() {

    private val flowId: String = checkNotNull(savedStateHandle["flowId"])

    /**
     * Trigger/condition/action whose settings should open on arrival, set when the import review
     * sends the user here to fix something. Consumed once so it doesn't reopen on every rotation.
     */
    var focusItemId: String? = savedStateHandle["focus"]
        private set

    fun consumeFocusItem() {
        focusItemId = null
    }

    val flow: StateFlow<Flow?> = repository.observeAll()
        .map { flows -> flows.find { it.id == flowId } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val globalVariables: StateFlow<List<GlobalVariable>> = globalVariableRepository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Global variable reference tokens (e.g. "g:counter") offered by the insert-variable menu. */
    val globalVariableRefs: StateFlow<List<String>> = globalVariables
        .map { list -> list.map { "${FlowInterpreter.GLOBAL_PREFIX}${it.name}" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // Same permission gate as the Flows list: enabling a flow that is missing permissions
    // must be blocked and walked through the guided setup, never written silently.
    private val _permissionReminder = MutableSharedFlow<PermissionReminder>(extraBufferCapacity = 1)
    val permissionReminder: SharedFlow<PermissionReminder> = _permissionReminder.asSharedFlow()

    private val setupManager = PermissionSetupManager(repository, permissionChecker)
    val permissionSetup: StateFlow<PermissionSetup?> = setupManager.setup
    val setupComplete: SharedFlow<PermissionSetupResult> = setupManager.complete

    fun beginPermissionSetup(id: String, autoEnable: Boolean) {
        viewModelScope.launch { setupManager.begin(id, autoEnable) }
    }

    fun advancePermissionSetup() {
        viewModelScope.launch { setupManager.advance() }
    }

    fun markPermissionAttempted(permissions: List<String>) = setupManager.markAttempted(permissions)

    fun skipCurrentPermission() {
        viewModelScope.launch { setupManager.skip() }
    }

    fun cancelPermissionSetup() = setupManager.cancel()

    fun addTrigger(trigger: Trigger) = edit { copy(triggers = triggers + trigger.armed()) }

    fun updateTrigger(trigger: Trigger) = edit {
        val armed = trigger.armed()
        copy(triggers = triggers.map { if (it.id == armed.id) armed else it })
    }

    /** Confirming a TIME trigger (re-)arms a "once" for its next occurrence; see [OnceTrigger]. */
    private fun Trigger.armed(): Trigger =
        if (type == TriggerType.TIME) withTextFields(OnceTrigger.stamp(config, System.currentTimeMillis())) else this

    fun removeTrigger(id: String) = edit { copy(triggers = triggers.filter { it.id != id }) }

    fun setTriggerLogic(logic: TriggerLogic) = edit { copy(triggerLogic = logic) }

    fun addCondition(condition: Condition) = edit { copy(conditions = conditions + condition) }

    fun updateCondition(condition: Condition) = edit {
        copy(conditions = conditions.map { if (it.id == condition.id) condition else it })
    }

    fun removeCondition(id: String) = edit { copy(conditions = conditions.filter { it.id != id }) }

    fun addAction(action: Action) = edit {
        copy(actions = actions + action.copy(order = actions.size))
    }

    /** Appends a batch of actions, assigning consecutive order indices. */
    fun addActions(newActions: List<Action>) = edit {
        val base = actions.size
        val indexed = newActions.mapIndexed { i, a -> a.copy(order = base + i) }
        copy(actions = actions + indexed)
    }

    /**
     * Inserts actions immediately after [anchorId] — the "add into this branch" path for
     * block markers (Menu Case / If / Else / Repeat), where appending at the end would
     * land the new action outside the block. Falls back to appending if the anchor is gone.
     */
    fun addActionsAfter(anchorId: String, newActions: List<Action>) = edit {
        val sorted = actions.sortedBy { it.order }.toMutableList()
        val idx = sorted.indexOfFirst { it.id == anchorId }
        val insertAt = if (idx == -1) sorted.size else idx + 1
        sorted.addAll(insertAt, newActions)
        copy(actions = sorted.mapIndexed { i, a -> a.copy(order = i) })
    }

    /**
     * Updates the SHOW_MENU action's title/options and synchronises the MENU_CASE
     * markers that follow it (by position). Extra options append empty cases;
     * removed options drop their case marker and any body actions up to the next case.
     */
    fun syncMenuBlock(showMenuId: String, newTitle: String, newOptions: List<String>) = edit {
        val sorted = actions.sortedBy { it.order }.toMutableList()
        val showMenuIdx = sorted.indexOfFirst { it.id == showMenuId }
        if (showMenuIdx == -1) return@edit this

        // Find matching END_MENU
        var depth = 0
        var endMenuIdx = -1
        for (k in showMenuIdx until sorted.size) {
            when (sorted[k].type) {
                ActionType.SHOW_MENU -> depth++
                ActionType.END_MENU -> { depth--; if (depth == 0) { endMenuIdx = k; break } }
                else -> {}
            }
        }
        if (endMenuIdx == -1) return@edit this

        // Collect direct MENU_CASE indices (depth=1)
        val caseStartIndices = mutableListOf<Int>()
        depth = 0
        for (k in showMenuIdx until endMenuIdx + 1) {
            when (sorted[k].type) {
                ActionType.SHOW_MENU -> depth++
                ActionType.END_MENU -> depth--
                ActionType.MENU_CASE -> if (depth == 1) caseStartIndices.add(k)
                else -> {}
            }
        }

        // Derive body ranges for each existing case
        val caseBodyRanges = caseStartIndices.mapIndexed { i, startIdx ->
            val bodyStart = startIdx + 1
            val bodyEnd = if (i + 1 < caseStartIndices.size) caseStartIndices[i + 1] else endMenuIdx
            bodyStart until bodyEnd
        }

        val optionsJson = kotlinx.serialization.json.Json.encodeToString(newOptions)
        val updatedShowMenu = sorted[showMenuIdx].withTextFields(
            mapOf("title" to newTitle, "options" to optionsJson),
        )

        // Build new block: for each new option reuse existing case (preserving body), add empty if new
        val newBlock = mutableListOf<Action>()
        newOptions.forEachIndexed { i, opt ->
            val caseId = if (i < caseStartIndices.size) sorted[caseStartIndices[i]].id
                         else java.util.UUID.randomUUID().toString()
            newBlock += Action(caseId, ActionType.MENU_CASE, mapOf("option" to opt), 0, true)
            if (i < caseBodyRanges.size) {
                newBlock += sorted.subList(caseBodyRanges[i].first, caseBodyRanges[i].last)
            }
        }

        val before = sorted.subList(0, showMenuIdx)
        val endMenu = sorted[endMenuIdx]
        val after = if (endMenuIdx + 1 < sorted.size) sorted.subList(endMenuIdx + 1, sorted.size) else emptyList()

        val all = (before + updatedShowMenu + newBlock + endMenu + after)
            .mapIndexed { i, a -> a.copy(order = i) }
        copy(actions = all)
    }

    fun updateAction(action: Action) = edit {
        copy(actions = actions.map { if (it.id == action.id) action else it })
    }

    fun removeAction(id: String) = edit {
        copy(
            actions = actions.filter { it.id != id }
                .mapIndexed { i, a -> a.copy(order = i) },
        )
    }

    /**
     * Re-inserts an action captured before [removeAction] at its original position —
     * the undo path of the delete snackbar. Orders are re-normalised afterwards.
     */
    fun restoreAction(action: Action) = edit {
        val sorted = actions.sortedBy { it.order }.toMutableList()
        sorted.add(action.order.coerceIn(0, sorted.size), action)
        copy(actions = sorted.mapIndexed { i, a -> a.copy(order = i) })
    }

    /** Adds a new variable ([originalName] = null) or replaces the one named [originalName]. */
    fun saveVariable(originalName: String?, variable: Variable) = edit {
        val others = variables.filter { it.name != originalName }
        copy(variables = others.filter { it.name != variable.name } + variable)
    }

    fun removeVariable(name: String) = edit {
        copy(variables = variables.filter { it.name != name })
    }

    private val _navigateToCopy = MutableSharedFlow<String>(extraBufferCapacity = 1)

    /** The id of a flow just created by [duplicateFlow] — the screen follows it to the copy. */
    val navigateToCopy: SharedFlow<String> = _navigateToCopy.asSharedFlow()

    /**
     * Saves a second flow holding everything this one holds, under [copyName].
     *
     * The copy is created switched off. A copy of an enabled flow would otherwise subscribe its
     * triggers the moment it was saved, and the user would have two flows doing the same thing
     * before they had touched anything — including two of the same alarm or geofence.
     */
    fun duplicateFlow(copyName: String) {
        viewModelScope.launch {
            val original = flow.value ?: return@launch
            val now = System.currentTimeMillis()
            // Fresh ids all the way down: a trigger's id is what the engine registers real system
            // resources under (a geofence request, an alarm), so two flows carrying the same
            // trigger id would fight over one registration.
            val copy = original.copy(
                id = java.util.UUID.randomUUID().toString(),
                name = copyName,
                enabled = false,
                createdAt = now,
                updatedAt = now,
                triggers = original.triggers.map { it.copy(id = java.util.UUID.randomUUID().toString()) },
                conditions = original.conditions.map { it.copy(id = java.util.UUID.randomUUID().toString()) },
                actions = original.actions.map { it.copy(id = java.util.UUID.randomUUID().toString()) },
            )
            repository.save(copy)
            _navigateToCopy.emit(copy.id)
        }
    }

    /** Where this flow came from in the store; null for a flow the user made or imported. */
    private val storeInstall: StateFlow<StoreInstallEntity?> =
        (storeInstalls?.observeAll() ?: flowOf(emptyList()))
            .map { rows -> rows.find { it.flowId == flowId } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** The store version "restore" would go back to, or null when there is nothing to restore. */
    val restorableVersion: StateFlow<Int?> = storeInstall
        .map { install -> install?.let(StoreUpdater::previousVersion) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** `malicious` or `broken` once the store withdrew this flow, for the banner on its page. */
    val revokedReason: StateFlow<String?> = storeInstall
        .map { it?.revokedReason }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _restored = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /** The store version a restore just put back, to say so. */
    val restored: SharedFlow<Int> = _restored.asSharedFlow()

    fun restoreStoreVersion() {
        val updater = storeUpdater ?: return
        viewModelScope.launch {
            val result = updater.restore(flowId)
            if (result is StoreUpdater.RestoreResult.Restored) _restored.emit(result.version)
        }
    }

    private val _confirmReenable = MutableStateFlow(false)

    /** True while the user is being asked whether to switch a withdrawn flow back on. */
    val confirmReenable: StateFlow<Boolean> = _confirmReenable.asStateFlow()

    fun dismissReenable() {
        _confirmReenable.value = false
    }

    /** @param confirmed the user already agreed to switch on a flow the store withdrew as unsafe. */
    fun setEnabled(enabled: Boolean, confirmed: Boolean = false) {
        if (enabled && !confirmed && revokedReason.value == StoreRevocationChecker.MALICIOUS) {
            _confirmReenable.value = true
            return
        }
        _confirmReenable.value = false
        viewModelScope.launch {
            // Block enabling while required permissions are missing — otherwise the engine
            // would subscribe the trigger and crash with a SecurityException. Guide the user
            // through the setup instead; on completion the flow is enabled automatically.
            if (enabled) {
                val current = flow.value ?: return@launch
                val missing = permissionChecker.missingPermissions(current)
                if (missing.isNotEmpty()) {
                    _permissionReminder.emit(
                        PermissionReminder(current.id, current.name, missing, autoEnableOnComplete = true),
                    )
                    return@launch
                }
            }
            repository.setEnabled(flowId, enabled)
        }
    }

    private val _editRejected = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val editRejected: SharedFlow<String> = _editRejected.asSharedFlow()

    suspend fun bindTapTarget(actionId: String, target: TargetSpec): Boolean =
        repository.updateExisting(flowId) { current ->
            current.bindUiTap(actionId, target).copy(updatedAt = System.currentTimeMillis())
        }

    /** Points any step that takes a `target` (set text, long press, set checked) at [target]. */
    suspend fun bindTarget(actionId: String, target: TargetSpec): Boolean =
        repository.updateExisting(flowId) { current ->
            current.bindRecordedTarget(actionId, target).copy(updatedAt = System.currentTimeMillis())
        }

    /** Points a wait or check step at [target] instead of the element it waits for now. */
    suspend fun bindWaitTarget(actionId: String, target: TargetSpec): Boolean =
        repository.updateExisting(flowId) { current ->
            current.retargetWait(actionId, target).copy(updatedAt = System.currentTimeMillis())
        }

    internal suspend fun saveTypedAction(
        original: Action,
        configText: String,
        policyText: String,
        completeBinding: Boolean,
    ): Boolean = repository.updateExisting(flowId) { current ->
        current.applyTypedActionEdit(original, configText, policyText, completeBinding, flowEngine::actionRejection)
            .copy(updatedAt = System.currentTimeMillis())
    }

    val controlledRun: StateFlow<RunningFlow?> = flowEngine.runningFlows
        .map { flows -> flows.firstOrNull { it.id == flowId && it.control != null } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _currentActionId = MutableStateFlow<String?>(null)
    val currentActionId: StateFlow<String?> = _currentActionId.asStateFlow()

    private var runJob: kotlinx.coroutines.Job? = null

    /**
     * Emits when a manual run was held back by the flow's own conditions. Without it, tapping Run
     * on a constrained flow looks like a bug: nothing happens and the only trace is a log entry.
     */
    private val _runSkipped = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val runSkipped: SharedFlow<Unit> = _runSkipped.asSharedFlow()

    suspend fun saveRunAnswers(answers: Map<String, String>) = repository.saveRunAnswers(flowId, answers)

    fun runNow(): Boolean {
        if (flow.value?.schemaVersion == 2) return flowEngine.requestUserRun(flowId)
        if (_isRunning.value) return false
        runJob = viewModelScope.launch {
            _isRunning.value = true
            yield()
            try {
                val status = flowEngine.runNow(flowId) { actionId ->
                    _currentActionId.value = actionId
                    delay(300)
                }
                if (status == ExecutionStatus.SKIPPED) _runSkipped.tryEmit(Unit)
            } finally {
                _isRunning.value = false
                _currentActionId.value = null
                runJob = null
            }
        }
        return true
    }

    fun debugRun(breakpoints: Set<String>): Boolean =
        flow.value?.schemaVersion == 2 &&
            flowEngine.requestUserRun(flowId, RunDebugOptions(pauseBeforeFirstStep = true, breakpoints = breakpoints))

    fun stepRun() {
        controlledRun.value?.let { flowEngine.stepRun(it.runId) }
    }

    fun runToAction(actionId: String) {
        controlledRun.value?.let { flowEngine.runToAction(it.runId, actionId) }
    }

    fun pauseOrResume() {
        val run = flowEngine.runningFlows.value.firstOrNull { it.id == flowId } ?: return
        when (run.control?.value?.phase) {
            RunPhase.RUNNING -> flowEngine.pauseRun(run.runId)
            RunPhase.PAUSED, RunPhase.WAITING_USER -> flowEngine.resumeRun(run.runId)
            else -> Unit
        }
    }

    fun cancelRun() {
        flowEngine.runningFlows.value.firstOrNull { it.id == flowId && it.control != null }
            ?.let { flowEngine.cancelRun(it.runId) }
        runJob?.cancel()
        runJob = null
    }

    fun reorderActions(fromIndex: Int, toIndex: Int) {
        val current = flow.value ?: return
        val sorted = current.actions.sortedBy { it.order }.toMutableList()
        sorted.add(toIndex, sorted.removeAt(fromIndex))
        val reordered = sorted.mapIndexed { i, a -> a.copy(order = i) }
        viewModelScope.launch {
            repository.save(current.copy(actions = reordered, updatedAt = System.currentTimeMillis()))
        }
    }

    fun updateDetails(name: String, description: String, icon: String?, iconColor: String?) =
        editAndRefreshShortcut {
            copy(name = name, description = description, icon = icon, iconColor = iconColor)
        }

    fun setIcon(icon: String?, iconColor: String?) =
        editAndRefreshShortcut { copy(icon = icon, iconColor = iconColor) }

    suspend fun exportFile(directory: File, fileName: String): File? {
        val document = exportDocument() ?: return null
        return withContext(Dispatchers.IO) {
            if (!directory.isDirectory) directory.mkdirs()
            check(directory.isDirectory) { "Could not open export directory" }
            if (document.assets.orEmpty().isEmpty()) {
                File(directory, "$fileName.flow").apply {
                    writeText(Json { prettyPrint = true }.encodeToString(document))
                }
            } else {
                File(directory, "$fileName.flowpack").also {
                    checkNotNull(assetStore).writePack(it, document)
                }
            }
        }
    }

    private suspend fun exportDocument(): FlowJson? {
        val f = flow.value ?: return null
        // A store flow's secrets (tokens) are the user's own; the recipient fills in theirs.
        val mask = storeSecrets?.maskFor(f.id) ?: SecretMask.NONE
        return f.toFlowJson().let { json ->
            // An asked-for value is the user's own answer (a plate, a name): the recipient gets the
            // question, not this device's answer.
            json.copy(variables = json.variables.map { v ->
                if (v.askOnRun && v.type == "STRING") v.copy(defaultValue = JsonPrimitive("")) else v
            })
        }.copy(
            // Declare the globals this flow uses so it still runs after import elsewhere;
            // only the declaration travels, never this device's live value.
            globalVariables = referencedGlobals(f).map { g ->
                GlobalVariableJson(g.name, g.type.name, g.defaultValue)
            },
        ).let { mask.blank(it) }
    }

    /** Globals named by a `{{g:x}}` reference or a `g:x` SET_VARIABLE target anywhere in [f]. */
    private fun referencedGlobals(f: Flow): List<GlobalVariable> {
        val text = (f.actions.flatMap { it.config.values } + f.triggers.flatMap { it.config.values } +
            f.conditions.flatMap { it.config.values }).joinToString("\n")
        val referenced = GLOBAL_REF_REGEX.findAll(text).map { it.groupValues[1].trim() }.toMutableSet()
        f.actions.flatMap {
            when (it.type) {
                ActionType.SET_VARIABLE -> listOfNotNull(it.config["variable_name"] ?: it.config["name"])
                ActionType.TEXT_TRANSFORM -> listOfNotNull(it.config["output_variable"])
                ActionType.UI_QUERY -> listOfNotNull(it.config["output_variable"], it.config["status_variable"])
                else -> emptyList()
            }
        }
            .filter { it.startsWith(FlowInterpreter.GLOBAL_PREFIX) }
            .forEach { referenced += it.removePrefix(FlowInterpreter.GLOBAL_PREFIX) }
        return globalVariables.value.filter { it.name in referenced }
    }

    private fun edit(transform: Flow.() -> Flow) {
        val current = flow.value ?: return
        if (current.schemaVersion == 2) {
            viewModelScope.launch {
                try {
                    repository.updateExisting(flowId) {
                        it.transform().validateV2Edit().copy(updatedAt = System.currentTimeMillis())
                    }
                } catch (error: IllegalArgumentException) {
                    _editRejected.emit(error.message.orEmpty())
                }
            }
        } else {
            val updated = current.transform().copy(updatedAt = System.currentTimeMillis())
            viewModelScope.launch { repository.save(updated) }
        }
    }

    /**
     * [edit] for the name and icon — the two fields a launcher shortcut also displays. The
     * background sync that pushes them out only runs while the engine service is alive, so refresh
     * here too, or a rename made with the master switch off never reaches the home screen.
     */
    private fun editAndRefreshShortcut(transform: Flow.() -> Flow) {
        val current = flow.value ?: return
        val updated = current.transform().copy(updatedAt = System.currentTimeMillis())
        viewModelScope.launch {
            repository.save(updated)
            shortcutSyncManager.refreshShortcut(updated)
        }
    }

    private companion object {
        // Both braces are escaped explicitly — an unescaped `}}` trips some Android regex engines.
        val GLOBAL_REF_REGEX = Regex("""\{\{${FlowInterpreter.GLOBAL_PREFIX}([^}]+)\}\}""")
    }
}
