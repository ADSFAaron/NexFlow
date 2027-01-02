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

import com.nexflow.prefs.OnboardingPrefs
import com.nexflow.share.acceptsShare
import com.nexflow.share.RunShareSheet
import android.content.Intent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.AddToHomeScreen
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Publish
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import com.nexflow.FlavorFeatures
import com.nexflow.FlavorGates
import com.nexflow.R
import com.nexflow.data.canDelete
import com.nexflow.data.duplicatesOption
import com.nexflow.data.menuOptions
import com.nexflow.data.offersStep
import com.nexflow.data.store.StoreUpdater
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.model.hasGuardedUiSteps
import com.nexflow.core.automation.trigger.TriggerVariables
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.data.RECORDABLE_TARGET_TYPES
import com.nexflow.data.askedVariables
import com.nexflow.data.recordedTarget
import com.nexflow.data.supportsUiSteps
import com.nexflow.data.uiTapConfig
import com.nexflow.data.waitTarget
import com.nexflow.executor.AskInputActionExecutor
import com.nexflow.executor.HttpActionExecutor
import com.nexflow.permissions.PermissionReminder
import com.nexflow.service.AllTriggersGate
import com.nexflow.service.FlowRecorder
import com.nexflow.service.TargetPreview
import com.nexflow.shortcut.PinShortcutHelper
import com.nexflow.ui.common.FlowIconPickerDialog
import com.nexflow.ui.common.FlowIcons
import com.nexflow.ui.common.NexMenu
import com.nexflow.ui.common.NexMenuItem
import com.nexflow.ui.common.PermissionSetupDialogs
import com.nexflow.ui.common.RecordingIntroDialog
import com.nexflow.ui.common.SettingsBackButton
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.aiGradientTint
import com.nexflow.ui.flows.AskVariablesDialog
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.NEGATE_KEY
import com.nexflow.ui.flows.detail.config.category
import com.nexflow.ui.flows.detail.config.configSummary
import com.nexflow.ui.flows.detail.config.ActionKind
import com.nexflow.ui.flows.detail.config.kind
import com.nexflow.ui.flows.detail.config.info
import java.io.File
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

// ---------------------------------------------------------------------------
// Public entry point
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlowDetailScreen(
    vm: FlowDetailViewModel = hiltViewModel(),
    onBack: () -> Unit,
    onEditWithAi: () -> Unit = {},
    onOpenFlow: (String) -> Unit = {},
    onSubmitToStore: () -> Unit = {},
) {
    val flow by vm.flow.collectAsState()

    // Duplicating opens the copy, so what the user edits next is the copy and not the original.
    LaunchedEffect(vm) { vm.navigateToCopy.collect { flowId -> onOpenFlow(flowId) } }

    // Crossfade loading → editor. contentKey limits the transition to the null ↔ loaded
    // switch, so ordinary flow edits (every save changes the state) don't re-animate.
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedContent(
        targetState = flow,
        contentKey = { it == null },
        transitionSpec = { fadeIn(fadeSpec) togetherWith fadeOut(fadeSpec) },
        label = "fd_loading",
    ) { loaded ->
        if (loaded == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
        } else {
            FlowDetailContent(
                f = loaded, vm = vm, onBack = onBack, onEditWithAi = onEditWithAi, onSubmitToStore = onSubmitToStore,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FlowDetailContent(
    f: Flow,
    vm: FlowDetailViewModel,
    onBack: () -> Unit,
    onEditWithAi: () -> Unit,
    onSubmitToStore: () -> Unit,
) {
    val locallyRunning by vm.isRunning.collectAsState()
    val legacyActionId by vm.currentActionId.collectAsState()
    val controlledRun by vm.controlledRun.collectAsState()
    val control = controlledRun?.control?.collectAsState()?.value
    val isRunning = locallyRunning || controlledRun != null
    val dispatchedActionId = controlledRun?.currentActionId?.collectAsState()?.value
    val currentActionId = control?.position?.actionId ?: dispatchedActionId ?: legacyActionId

    var showDebugSetup by rememberSaveable { mutableStateOf(false) }
    var showRunTo by rememberSaveable { mutableStateOf(false) }

    var showTriggerPicker by rememberSaveable { mutableStateOf(false) }
    var showConditionPicker by rememberSaveable { mutableStateOf(false) }
    var showActionPicker by rememberSaveable { mutableStateOf(false) }
    // Non-null while the action picker was opened from a block marker's "+" (Menu Case /
    // If / Else / Repeat): the chosen action is inserted right after this id, inside the
    // branch, instead of being appended after the block's End marker.
    var insertAnchorId by rememberSaveable { mutableStateOf<String?>(null) }
    // Saveable so an open config dialog (and what it points at) survives rotation and
    // process death — otherwise a screen rotation silently discards the user's input.
    var pendingConfig by rememberSaveable(stateSaver = PendingConfigSaver) {
        mutableStateOf<PendingConfig?>(null)
    }
    var showRenameDialog by rememberSaveable { mutableStateOf(false) }
    var showIconPicker by rememberSaveable { mutableStateOf(false) }
    var askBeforeRun by rememberSaveable { mutableStateOf(false) }

    // Recording from this page: steps appended to this flow, or one step's target. When it
    // finishes the app comes back here; the flow already shows the change, the toast says what it was.
    val recordContext = LocalContext.current
    val recorder = remember(recordContext) { FlowRecorder.from(recordContext) }
    val recording by recorder.state.collectAsState()
    // Waiting behind the first-time explanation: "" records new steps, an action's id that step's
    // target. A Mode itself cannot be saved across a turn of the phone.
    var explainRecording by rememberSaveable { mutableStateOf<String?>(null) }
    val record: (FlowRecorder.Mode) -> Unit = { mode ->
        if (recorder.start(mode)) {
            val hint = if (mode is FlowRecorder.Mode.Bind) R.string.recording_bind_started else R.string.recording_started
            android.widget.Toast.makeText(recordContext, hint, android.widget.Toast.LENGTH_LONG).show()
            (recordContext as? android.app.Activity)?.moveTaskToBack(true)
        } else {
            android.widget.Toast.makeText(recordContext, R.string.recording_unavailable, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    val startRecording: (FlowRecorder.Mode) -> Unit = { mode ->
        pendingConfig = null
        if (OnboardingPrefs.isRecordingExplained(recordContext)) {
            record(mode)
        } else {
            explainRecording = (mode as? FlowRecorder.Mode.Bind)?.actionId.orEmpty()
        }
    }
    explainRecording?.let { actionId ->
        RecordingIntroDialog(
            onStart = {
                explainRecording = null
                OnboardingPrefs.setRecordingExplained(recordContext)
                record(if (actionId.isEmpty()) FlowRecorder.Mode.Append(f.id) else FlowRecorder.Mode.Bind(f.id, actionId))
            },
            onDismiss = { explainRecording = null },
        )
    }
    // Steps that point at an element can take it from a recorded touch.
    val recordTarget: (Action) -> (() -> Unit)? = { action ->
        if (recording.available && action.type in RECORDABLE_TARGET_TYPES) {
            { startRecording(FlowRecorder.Mode.Bind(f.id, action.id)) }
        } else null
    }
    // ...and can be tried on the live screen before saving: the app opens with what it finds outlined.
    val preview = remember(recordContext) { TargetPreview.from(recordContext) }
    val previewAvailable by preview.available.collectAsState()
    val previewTarget: (Action) -> ((TargetSpec) -> Unit)? = { action ->
        if (previewAvailable) {
            { spec ->
                // A wait is met by the element itself; a step acts on the clickable row around it.
                val ancestor = when (action.type) {
                    ActionType.UI_TAP -> action.uiTapConfig().allowClickableAncestor
                    ActionType.UI_WAIT, ActionType.UI_ASSERT -> false
                    else -> true
                }
                if (preview.start(spec, ancestor)) {
                    (recordContext as? android.app.Activity)?.moveTaskToBack(true)
                } else {
                    android.widget.Toast.makeText(recordContext, R.string.preview_unavailable, android.widget.Toast.LENGTH_LONG).show()
                }
            }
        } else null
    }
    val failedText = stringResource(R.string.recording_failed)
    val appliedText = stringResource(R.string.recording_applied)
    val unboundText = pluralStringResource(R.plurals.recording_unbound, recording.unbound, recording.unbound)
    LaunchedEffect(recording.savedFlowId, recording.failed) {
        if (recording.newFlow || recording.savedFlowId != f.id && !recording.failed) return@LaunchedEffect
        val unbound = recording.unbound
        val failed = recording.failed
        recorder.consumeSaved()
        val text = when {
            failed -> failedText
            unbound > 0 -> unboundText
            else -> appliedText
        }
        android.widget.Toast.makeText(recordContext, text, android.widget.Toast.LENGTH_LONG).show()
    }
    // Outside the dialog: closing it must not cancel saving the answers and starting the run.
    val askScope = rememberCoroutineScope()
    // A flow that takes a share asks for what it would have been shared before it runs.
    var shareBeforeRun by remember { mutableStateOf(false) }
    if (askBeforeRun) {
        val askContext = LocalContext.current
        AskVariablesDialog(
            flow = f,
            onRun = { answers ->
                askBeforeRun = false
                askScope.launch {
                    vm.saveRunAnswers(answers)
                    if (f.acceptsShare) {
                        shareBeforeRun = true
                    } else {
                        vm.runNow()
                        android.widget.Toast.makeText(askContext, R.string.fd_flow_started, android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onDismiss = { askBeforeRun = false },
        )
    }

    // Arriving from the import review's "Fix now": open the settings of the exact item it was
    // about. Consumed immediately so returning here later doesn't reopen the dialog.
    LaunchedEffect(f.id) {
        val focusId = vm.focusItemId ?: return@LaunchedEffect
        vm.consumeFocusItem()
        pendingConfig = when {
            f.triggers.any { it.id == focusId } -> PendingConfig.EditTrigger(focusId)
            f.conditions.any { it.id == focusId } -> PendingConfig.EditCondition(focusId)
            f.actions.any { it.id == focusId } -> PendingConfig.EditAction(focusId)
            // The item was already deleted, or it is a menu block the editor opens as a whole.
            else -> null
        }
    }
    // null = closed; Variable with blank name = creating a new one
    var editingVariable by rememberSaveable(stateSaver = EditingVariableSaver) {
        mutableStateOf<Variable?>(null)
    }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = LocalResources.current
    if (shareBeforeRun) {
        RunShareSheet(
            flow = f,
            onRun = { variables ->
                shareBeforeRun = false
                val started = vm.runNow(variables)
                val message = if (started) R.string.fd_flow_started else R.string.run_control_start_failed
                scope.launch { snackbarHostState.showSnackbar(resources.getString(message)) }
            },
            onDismiss = { shareBeforeRun = false },
        )
    }
    LaunchedEffect(vm, resources) {
        vm.moveReverted.collect {
            snackbarHostState.showSnackbar(resources.getString(R.string.fd_move_breaks_block))
        }
    }

    LaunchedEffect(vm, resources) {
        vm.editRejected.collect { detail ->
            snackbarHostState.showSnackbar(resources.getString(R.string.fd_v2_edit_failed, detail))
        }
    }

    val pinUnsupportedMessage = stringResource(R.string.fd_pin_shortcut_unsupported)
    val onPinShortcut: () -> Unit = {
        if (PinShortcutHelper.isSupported(context)) {
            PinShortcutHelper.pin(context, f)
        } else {
            scope.launch { snackbarHostState.showSnackbar(pinUnsupportedMessage) }
        }
    }

    // Deleting a trigger/action/variable is one tap with no confirmation, so every delete
    // must be recoverable: show a snackbar whose Undo action re-inserts the captured item.
    val showDeletedSnackbar: (String, () -> Unit) -> Unit = { label, undo ->
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = resources.getString(R.string.snackbar_deleted, label),
                actionLabel = resources.getString(R.string.action_undo),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    // Enabling from this screen goes through the same permission gate as the Flows list:
    // missing permissions block the toggle and open the reminder + guided setup instead.
    var permissionReminder by remember { mutableStateOf<PermissionReminder?>(null) }
    val permissionSetup by vm.permissionSetup.collectAsState()
    LaunchedEffect(vm) {
        vm.permissionReminder.collect { permissionReminder = it }
    }
    val restorable by vm.restorable.collectAsState()
    val revokedReason by vm.revokedReason.collectAsState()
    val confirmReenable by vm.confirmReenable.collectAsState()
    if (confirmReenable) {
        ReenableWithdrawnDialog(
            onConfirm = { vm.setEnabled(true, confirmed = true) },
            onDismiss = vm::dismissReenable,
        )
    }
    LaunchedEffect(vm, resources) {
        vm.restored.collect { version ->
            snackbarHostState.showSnackbar(resources.getString(R.string.fd_store_restored, version))
        }
    }
    // A run the flow's own conditions held back has no visible effect otherwise.
    LaunchedEffect(vm) {
        vm.runSkipped.collect { snackbarHostState.showSnackbar(resources.getString(it)) }
    }
    LaunchedEffect(vm) {
        vm.setupComplete.collect { result ->
            val msg = if (result.allGranted) {
                resources.getString(R.string.flows_perm_setup_done, result.flowName)
            } else {
                resources.getString(R.string.flows_perm_setup_incomplete, result.flowName)
            }
            snackbarHostState.showSnackbar(msg)
        }
    }

    PermissionSetupDialogs(
        reminder = permissionReminder,
        onReminderDismiss = { permissionReminder = null },
        onBeginSetup = { vm.beginPermissionSetup(it.flowId, it.autoEnableOnComplete) },
        setup = permissionSetup,
        onAdvance = vm::advancePermissionSetup,
        onMarkAttempted = vm::markPermissionAttempted,
        onSkip = vm::skipCurrentPermission,
        onCancel = vm::cancelPermissionSetup,
    )

    val globalVariableRefs by vm.globalVariableRefs.collectAsState()
    val flowVariables = remember(f.actions, f.variables, f.triggers, globalVariableRefs) {
        (
            f.variables.map { it.name } +
                f.actions.filter { it.type == ActionType.SET_VARIABLE }
                    .mapNotNull { it.config["variable_name"]?.takeIf { n -> n.isNotBlank() } } +
                // What an HTTP request stores: the variable the user named for the response, plus
                // the status code every request publishes. Branching on an API reply is the point
                // of the action, and without these the Save gate would reject the {{ref}} for it.
                f.actions.filter { it.type == ActionType.HTTP_REQUEST }
                    .flatMap { action ->
                        listOfNotNull(
                            action.config["response_var"]?.trim()?.takeIf { n -> n.isNotBlank() },
                            HttpActionExecutor.STATUS_VARIABLE,
                        )
                    } +
                // What the run itself produces: typed answers and edited pictures.
                f.actions.filter { it.type == ActionType.ASK_INPUT || it.type == ActionType.IMAGE_EDIT }
                    .mapNotNull { it.config[AskInputActionExecutor.KEY_OUTPUT]?.trim()?.takeIf { n -> n.isNotBlank() } } +
                // Global (cross-flow) variables, referenced as {{g:name}}.
                globalVariableRefs +
                // What this flow's triggers report about the event, as {{trigger.name}} —
                // offered by the insert menu and accepted by the dialog's unknown-reference
                // check, which would otherwise block Save on a perfectly valid reference.
                f.triggers.flatMap { trigger ->
                    TriggerVariables.keysFor(trigger.type).map { "${TriggerVariables.PREFIX}$it" }
                }
            ).distinct()
    }

    val lazyListState = rememberLazyListState()
    val sortedActions = remember(f.actions) { f.actions.sortedBy { it.order } }
    val reorderState = rememberReorderableLazyListState(lazyListState) { from, to ->
        val fromId = from.key as? String ?: return@rememberReorderableLazyListState
        val toId = to.key as? String ?: return@rememberReorderableLazyListState
        val cur = vm.flow.value?.actions?.sortedBy { it.order } ?: return@rememberReorderableLazyListState
        val fromIdx = cur.indexOfFirst { it.id == fromId }
        val toIdx = cur.indexOfFirst { it.id == toId }
        if (fromIdx >= 0 && toIdx >= 0) vm.reorderActions(fromIdx, toIdx)
    }

    val onShare: () -> Unit = {
        val safeName = f.name
            .replace(Regex("""[/\\:*?"<>|]"""), "_")
            .trim()
            .take(80)
            .ifBlank { "flow" }
        scope.launch {
            try {
                val file = vm.exportFile(File(context.cacheDir, "flow_exports"), safeName) ?: return@launch
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, file.name)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(intent, resources.getString(R.string.fd_export_flow)))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                snackbarHostState.showSnackbar(resources.getString(R.string.fd_export_failed))
            }
        }
    }

    Scaffold(
        // The settings pages' page colour; the bar stays small (the editor needs the rows more
        // than a large title) but takes the same colour and back button.
        containerColor = SettingsDefaults.pageColor,
        topBar = {
            TopAppBar(
                colors = SettingsDefaults.topAppBarColors(),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // The visible circle stays 34dp, but the clickable node is expanded to
                        // the 48dp accessibility minimum (minimumInteractiveComponentSize);
                        // end padding compensates for the extra 7dp so spacing looks the same.
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .padding(end = 5.dp)
                                .minimumInteractiveComponentSize()
                                .clip(CircleShape)
                                .clickable { showIconPicker = true },
                        ) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(34.dp)
                                    .background(
                                        FlowIcons.color(f.iconColor) ?: MaterialTheme.colorScheme.primary,
                                        CircleShape,
                                    ),
                            ) {
                                Icon(
                                    FlowIcons.vector(f.icon),
                                    contentDescription = stringResource(R.string.fd_change_icon),
                                    tint = Color.White,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                        Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                },
                navigationIcon = { SettingsBackButton(onBack) },
                // One overflow, not a row of icons. Every icon here is a whole flow name's
                // worth of title taken away, and the name is the only thing on this screen that
                // says which flow is being edited — with three of them, a duplicate could not be
                // told from its original. None of these three is used often enough to earn that.
                actions = {
                    // stringResource, not context.getString: a resource read through
                    // LocalContext is not invalidated when the Configuration changes.
                    val copyName = stringResource(R.string.fd_copy_name, f.name)
                    var menuOpen by remember { mutableStateOf(false) }
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.action_more))
                    }
                    // A list rather than a row of DropdownMenuItem calls: the expressive menu
                    // shapes each row by its position, and half of these rows are conditional.
                    val menuItems = buildList<NexMenuItem> {
                        if (f.hasGuardedUiSteps && !isRunning && f.actions.any { it.enabled }) {
                            add(
                                NexMenuItem(
                                    text = stringResource(R.string.run_debug_start),
                                    icon = Icons.Filled.PlayArrow,
                                    onClick = {
                                        menuOpen = false
                                        showDebugSetup = true
                                    },
                                ),
                            )
                        }
                        add(
                            NexMenuItem(
                                text = stringResource(R.string.fd_edit_flow),
                                icon = Icons.Outlined.Edit,
                                onClick = {
                                    menuOpen = false
                                    showRenameDialog = true
                                },
                            ),
                        )
                        add(
                            NexMenuItem(
                                text = stringResource(R.string.fd_duplicate_flow),
                                icon = Icons.Outlined.ContentCopy,
                                onClick = {
                                    menuOpen = false
                                    vm.duplicateFlow(copyName)
                                },
                            ),
                        )
                        add(
                            NexMenuItem(
                                text = stringResource(R.string.store_submit_title),
                                icon = Icons.Outlined.Publish,
                                onClick = {
                                    menuOpen = false
                                    onSubmitToStore()
                                },
                            ),
                        )
                        restorable?.let { what ->
                            add(
                                NexMenuItem(
                                    // No version number: "version 1" reads as the old flow format, not the store's.
                                    text = stringResource(
                                        if (what == StoreUpdater.Restorable.UNDO) R.string.fd_store_restore else R.string.fd_store_redo,
                                    ),
                                    icon = Icons.Outlined.History,
                                    onClick = {
                                        menuOpen = false
                                        vm.restoreStoreVersion()
                                    },
                                ),
                            )
                        }
                        add(
                            NexMenuItem(
                                text = stringResource(R.string.fd_pin_shortcut),
                                icon = Icons.AutoMirrored.Outlined.AddToHomeScreen,
                                onClick = {
                                    menuOpen = false
                                    onPinShortcut()
                                },
                            ),
                        )
                    }
                    NexMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, items = menuItems)
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            FlowControlsBar(
                enabled = f.enabled,
                isRunning = isRunning,
                onToggle = { vm.setEnabled(it) },
                onShare = onShare,
                onEditWithAi = onEditWithAi,
                runPhase = control?.phase,
                onPauseOrResume = vm::pauseOrResume,
                onRun = {
                    if (f.askedVariables.isNotEmpty()) {
                        askBeforeRun = true
                    } else if (f.acceptsShare) {
                        shareBeforeRun = true
                    } else {
                        val started = vm.runNow()
                        val message = if (started) R.string.fd_flow_started else R.string.run_control_start_failed
                        scope.launch { snackbarHostState.showSnackbar(resources.getString(message)) }
                    }
                },
                onStop = {
                    vm.cancelRun()
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.fd_flow_stopped)) }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            state = lazyListState,
            contentPadding = innerPadding,
            modifier = Modifier.fillMaxSize(),
        ) {

            revokedReason?.let { reason ->
                item(key = "store_revoked") { StoreRevokedBanner(reason) }
            }

            if (control?.phase == RunPhase.WAITING_USER && !control.reason.isNullOrBlank()) {
                item {
                    ListItem(
                        overlineContent = { Text(stringResource(R.string.act_ui_wait_for_user_label)) },
                        headlineContent = { Text(control.reason.orEmpty()) }
                    )
                }
            }

            val position = control?.position
            if (control?.phase == RunPhase.PAUSED && position != null) {
                item {
                    ListItem(
                        headlineContent = {
                            val action = sortedActions.firstOrNull { it.id == position.actionId }
                            Text(action?.type?.info(context)?.label ?: position.actionId)
                        },
                        supportingContent = {
                            if (position.iteration > 0) {
                                Text(stringResource(R.string.run_debug_iteration, position.iteration))
                            }
                        },
                    )
                    Row(Modifier.padding(horizontal = 16.dp)) {
                        TextButton(onClick = vm::stepRun) { Text(stringResource(R.string.run_debug_step)) }
                        TextButton(onClick = { showRunTo = true }) { Text(stringResource(R.string.run_debug_run_to)) }
                    }
                }
            }

            // ---- DESCRIPTION ----
            if (f.description.isNotBlank()) {
                item {
                    Text(
                        f.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
                    )
                }
            }

            // ---- TRIGGERS ----
            item {
                SectionHeader(
                    title = stringResource(R.string.fd_section_when),
                    trailing = if (f.triggers.size > 1) {
                        {
                            TriggerLogicToggle(
                                logic = f.triggerLogic,
                                onSelect = { vm.setTriggerLogic(it) },
                            )
                        }
                    } else null,
                )
            }


            itemsIndexed(f.triggers, key = { _, t -> t.id }) { index, trigger ->
                val ti = trigger.type.info(context)
                // animateItem: added/removed/undone rows slide into place instead of popping.
                // The row is the way in; deleting is in the dialog it opens.
                GroupedItem(
                    index = index,
                    count = f.triggers.size + 1,
                    modifier = Modifier.animateItem(),
                    onClick = { pendingConfig = PendingConfig.EditTrigger(trigger.id) },
                ) {
                    TriggerOrActionRow(
                        icon = { Icon(ti.icon, contentDescription = null, modifier = Modifier.size(24.dp)) },
                        headline = ti.label,
                        supporting = trigger.type.configSummary(context, trigger.config),
                    )
                }
            }

            item(key = "add_trigger") {
                GroupedItem(
                    index = f.triggers.size,
                    count = f.triggers.size + 1,
                    modifier = Modifier.animateItem(),
                    onClick = { showTriggerPicker = true },
                ) {
                    AddRowContent(stringResource(R.string.fd_add_trigger))
                }
            }

            // Below the group, as the settings pages put a group's footer: between the title
            // and the tiles it pushed this section's tiles further down than the others'.
            if (f.triggers.isEmpty()) {
                item(key = "add_trigger_hint") { SectionFooter(stringResource(R.string.fd_no_triggers)) }
            }
            // ALL is a combination over time, not a state — say how long it waits, otherwise the
            // toggle reads as "and" and a flow that never fires looks broken.
            if (f.triggerLogic == TriggerLogic.ALL && f.triggers.size > 1) {
                item(key = "logic_hint") {
                    SectionFooter(
                        pluralStringResource(
                            R.plurals.fd_logic_all_hint,
                            (AllTriggersGate.DEFAULT_WINDOW_MS / 60_000).toInt(),
                            (AllTriggersGate.DEFAULT_WINDOW_MS / 60_000).toInt(),
                        ),
                    )
                }
            }


            // ---- CONDITIONS (constraints) ----
            item { SectionHeader(stringResource(R.string.fd_section_only_if)) }


            itemsIndexed(f.conditions, key = { _, c -> c.id }) { index, condition ->
                // A type this build doesn't know (hand-edited file, MacroDroid import) is shown
                // as-is with a warning: the engine refuses to run the flow rather than ignore a
                // constraint it can't check, so the row must say why.
                val knownType = remember(condition.type) { ConditionType.fromId(condition.type) }
                val ci = knownType?.info(context)
                GroupedItem(
                    index = index,
                    count = f.conditions.size + 1,
                    modifier = Modifier.animateItem(),
                    // An unknown type opens a dialog that says so and offers to delete it.
                    onClick = { pendingConfig = PendingConfig.EditCondition(condition.id) },
                ) {
                    TriggerOrActionRow(
                        icon = {
                            Icon(
                                ci?.icon ?: Icons.Outlined.ErrorOutline,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        headline = ci?.label ?: condition.type,
                        supporting = knownType?.configSummary(context, condition.config, condition.negate)
                            ?: stringResource(R.string.cnd_unsupported),
                    )
                }
            }

            item(key = "add_condition") {
                GroupedItem(
                    index = f.conditions.size,
                    count = f.conditions.size + 1,
                    modifier = Modifier.animateItem(),
                    onClick = { showConditionPicker = true },
                ) {
                    AddRowContent(stringResource(R.string.fd_add_condition))
                }
            }

            // Below the group, as the settings pages put a group's footer: between the title
            // and the tiles it pushed this section's tiles further down than the others'.
            if (f.conditions.isEmpty()) {
                item(key = "add_condition_hint") { SectionFooter(stringResource(R.string.fd_no_conditions)) }
            }


            // ---- ACTIONS ----
            item { SectionHeader(stringResource(R.string.fd_section_then)) }


            itemsIndexed(sortedActions, key = { _, a -> a.id }) { index, action ->
                val haptic = LocalHapticFeedback.current
                ReorderableItem(reorderState, key = action.id) { isDragging ->
                    val ai = action.kind.info(context)
                    val isExecuting = currentActionId == action.id
                    GroupedItem(
                        index = index,
                        count = sortedActions.size + 1,
                        highlighted = isExecuting,
                        dragging = isDragging,
                        // Long-press anywhere on the row to start reordering (no visible handle).
                        dragModifier = if (isExecuting) Modifier else Modifier.longPressDraggableHandle(
                            onDragStarted = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                vm.startDrag()
                            },
                            onDragStopped = { vm.finishDrag() },
                        ),
                        // Tap edits, long-press drags: the two gestures do not overlap.
                        onClick = { pendingConfig = PendingConfig.EditAction(action.id) },
                    ) {
                        TriggerOrActionRow(
                            icon = {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(ai.icon, contentDescription = null, modifier = Modifier.size(24.dp))
                                }
                            },
                            headline = ai.label,
                            supporting = when {
                                action.origin?.bindingStatus == BindingStatus.NEEDS_BINDING ->
                                    stringResource(R.string.fd_tap_target_pending)
                                // What the step looks for, in words: "Wait for “Wi‑Fi” to appear".
                                else -> TargetText.step(context, action)
                                    ?: action.kind.configSummary(context, action.config)
                            },
                            isExecuting = isExecuting,
                            // Branch markers get a "+" that inserts the new action INSIDE the
                            // branch — plain "Add Action" would land it after the End marker.
                            onAddBranchAction = if (action.type in branchStartTypes) {
                                {
                                    insertAnchorId = action.id
                                    showActionPicker = true
                                }
                            } else null,
                        )
                    }
                }
            }

            // Screen steps can only be recorded into a v2 flow, and only where the service can record.
            val canRecord = recording.available
            item(key = "add_action") {
                GroupedItem(
                    index = sortedActions.size,
                    count = sortedActions.size + if (canRecord) 2 else 1,
                    modifier = Modifier.animateItem(),
                    onClick = { showActionPicker = true },
                ) {
                    AddRowContent(stringResource(R.string.fd_add_action))
                }
            }
            if (canRecord) {
                item(key = "record_steps") {
                    GroupedItem(
                        index = sortedActions.size + 1,
                        count = sortedActions.size + 2,
                        modifier = Modifier.animateItem(),
                        onClick = { startRecording(FlowRecorder.Mode.Append(f.id)) },
                    ) {
                        AddRowContent(stringResource(R.string.fd_record_steps), Icons.Outlined.FiberManualRecord)
                    }
                }
            }

            // Below the group, as the settings pages put a group's footer: between the title
            // and the tiles it pushed this section's tiles further down than the others'.
            if (f.actions.isEmpty()) {
                item(key = "add_action_hint") { SectionFooter(stringResource(R.string.fd_no_actions)) }
            }


            // ---- VARIABLES ----
            item { SectionHeader(stringResource(R.string.fd_section_variables)) }


            itemsIndexed(f.variables, key = { _, v -> "var_${v.name}" }) { index, variable ->
                GroupedItem(
                    index = index,
                    count = f.variables.size + 1,
                    modifier = Modifier.animateItem(),
                    onClick = { editingVariable = variable },
                ) {
                    TriggerOrActionRow(
                        icon = { Icon(Icons.Outlined.Code, contentDescription = null, modifier = Modifier.size(24.dp)) },
                        headline = variable.name,
                        supporting = variable.defaultValue.ifBlank { stringResource(R.string.fd_empty_value) },
                    )
                }
            }

            item(key = "add_variable") {
                GroupedItem(
                    index = f.variables.size,
                    count = f.variables.size + 1,
                    modifier = Modifier.animateItem(),
                    onClick = { editingVariable = Variable("", VariableType.STRING, "") },
                ) {
                    AddRowContent(stringResource(R.string.fd_add_variable))
                }
            }

            // Below the group, as the settings pages put a group's footer: between the title
            // and the tiles it pushed this section's tiles further down than the others'.
            if (f.variables.isEmpty()) {
                item(key = "add_variable_hint") { SectionFooter(stringResource(R.string.fd_no_variables)) }
            }

            item { Spacer(Modifier.height(8.dp)) }

        }
    }

    if (showDebugSetup) {
        DebugStepDialog(
            actions = sortedActions.filter { it.enabled },
            selectingBreakpoints = true,
            onDismiss = { showDebugSetup = false },
            onConfirm = { selected ->
                showDebugSetup = false
                val started = vm.debugRun(selected)
                if (!started) scope.launch {
                    snackbarHostState.showSnackbar(resources.getString(R.string.run_control_start_failed))
                }
            },
        )
    }

    if (showRunTo && control?.phase == RunPhase.PAUSED) {
        DebugStepDialog(
            actions = sortedActions.filter { it.enabled && it.id != control.position?.actionId },
            selectingBreakpoints = false,
            onDismiss = { showRunTo = false },
            onConfirm = { selected ->
                showRunTo = false
                selected.singleOrNull()?.let(vm::runToAction)
            },
        )
    }

    if (showTriggerPicker) {
        val alreadyHasManual = f.triggers.any { it.type == TriggerType.MANUAL }
        SearchPickerSheet(
            entries = remember(alreadyHasManual) {
                TriggerType.entries
                    .filter { it !in FlavorFeatures.hiddenTriggerTypes }
                    .filter { !(it == TriggerType.MANUAL && alreadyHasManual) }
                    .map {
                        val ti = it.info(context)
                        PickerEntry(it, ti.label, ti.icon, ti.description, resources.getString(it.category.labelRes), it.category.ordinal)
                    }
            },
            searchPlaceholder = stringResource(R.string.fd_search_triggers),
            onSelect = { type ->
                showTriggerPicker = false
                val ti = type.info(context)
                if (ti.fields.isEmpty()) {
                    vm.addTrigger(Trigger(UUID.randomUUID().toString(), type, emptyMap()))
                } else {
                    pendingConfig = PendingConfig.NewTrigger(type)
                }
            },
            onDismiss = { showTriggerPicker = false },
        )
    }

    if (showConditionPicker) {
        SearchPickerSheet(
            entries = remember {
                ConditionType.entries.map {
                    val ci = it.info(context)
                    PickerEntry(it, ci.label, ci.icon, ci.description, resources.getString(it.category.labelRes), it.category.ordinal)
                }
            },
            searchPlaceholder = stringResource(R.string.fd_search_conditions),
            onSelect = { type ->
                showConditionPicker = false
                pendingConfig = PendingConfig.NewCondition(type)
            },
            onDismiss = { showConditionPicker = false },
        )
    }

    if (showActionPicker) {
        SearchPickerSheet(
            entries = remember(f.actions) {
                val screenSteps = if (supportsUiSteps) ActionKind.screenKinds else emptyList()
                val types = ActionType.entries.filter { it !in FlavorFeatures.hiddenActionTypes && f.offersStep(it) }
                (types.map { ActionKind(it) } + screenSteps)
                    .map {
                        val ai = it.info(context)
                        PickerEntry(it, ai.label, ai.icon, ai.description, resources.getString(it.type.category.labelRes), it.type.category.ordinal)
                    }
            },
            searchPlaceholder = stringResource(R.string.fd_search_actions),
            onSelect = { type ->
                showActionPicker = false
                val anchor = insertAnchorId
                insertAnchorId = null
                val ai = type.info(context)
                if (ai.fields.isEmpty()) {
                    val newAction = type.toAction(emptyMap(), f.actions.size)
                    if (anchor != null) vm.addActionsAfter(anchor, listOf(newAction))
                    else vm.addAction(newAction)
                } else {
                    pendingConfig = PendingConfig.NewAction(type, anchor)
                }
            },
            onDismiss = {
                showActionPicker = false
                insertAnchorId = null
            },
        )
    }

    pendingConfig?.let { cfg ->
        when (cfg) {
            is PendingConfig.NewTrigger -> ConfigDialog(
                title = cfg.type.info(context).label,
                fields = cfg.type.info(context).fields,
                initialValues = emptyMap(),
                availableVariables = flowVariables,
                onConfirm = { values ->
                    vm.addTrigger(Trigger(UUID.randomUUID().toString(), cfg.type, values))
                    pendingConfig = null
                },
                onDismiss = { pendingConfig = null },
            )
            is PendingConfig.EditTrigger -> {
                // Resolved by id: the saveable PendingConfig only stores the id, and the
                // trigger may be gone after a restore — then there is nothing to edit.
                val trigger = f.triggers.find { it.id == cfg.triggerId }
                if (trigger != null) {
                    ConfigDialog(
                        title = trigger.type.info(context).label,
                        fields = trigger.type.info(context).fields,
                        initialValues = trigger.config,
                        availableVariables = flowVariables,
                        onConfirm = { values ->
                            vm.updateTrigger(trigger.withTextFields(values))
                            pendingConfig = null
                        },
                        onDismiss = { pendingConfig = null },
                        onDelete = {
                            pendingConfig = null
                            vm.removeTrigger(trigger.id)
                            showDeletedSnackbar(trigger.type.info(context).label) { vm.addTrigger(trigger) }
                        },
                    )
                }
            }
            // Conditions carry `negate` outside their config map, so the dialog trades it through
            // the reserved NEGATE_KEY toggle and it is split back off here.
            is PendingConfig.NewCondition -> ConfigDialog(
                title = cfg.type.info(context).label,
                fields = cfg.type.info(context).fields,
                initialValues = emptyMap(),
                availableVariables = flowVariables,
                onConfirm = { values ->
                    vm.addCondition(
                        Condition(
                            id = UUID.randomUUID().toString(),
                            type = cfg.type.name,
                            config = values - NEGATE_KEY,
                            negate = values[NEGATE_KEY] == "true",
                        ),
                    )
                    pendingConfig = null
                },
                onDismiss = { pendingConfig = null },
            )
            is PendingConfig.EditCondition -> {
                val condition = f.conditions.find { it.id == cfg.conditionId }
                val type = condition?.let { ConditionType.fromId(it.type) }
                val deleteCondition: () -> Unit = {
                    pendingConfig = null
                    if (condition != null) {
                        vm.removeCondition(condition.id)
                        showDeletedSnackbar(type?.info(context)?.label ?: condition.type) { vm.addCondition(condition) }
                    }
                }
                if (condition != null && type == null) {
                    // Nothing this build can configure — but it must still be deletable, and
                    // the row no longer has a delete button of its own.
                    UnsupportedConditionDialog(
                        typeId = condition.type,
                        onDelete = deleteCondition,
                        onDismiss = { pendingConfig = null },
                    )
                }
                if (condition != null && type != null) {
                    ConfigDialog(
                        title = type.info(context).label,
                        fields = type.info(context).fields,
                        initialValues = condition.config + (NEGATE_KEY to condition.negate.toString()),
                        availableVariables = flowVariables,
                        onConfirm = { values ->
                            vm.updateCondition(
                                condition.withTextFields(
                                    fields = values - NEGATE_KEY,
                                    negate = values[NEGATE_KEY] == "true",
                                ),
                            )
                            pendingConfig = null
                        },
                        onDismiss = { pendingConfig = null },
                        onDelete = deleteCondition,
                    )
                }
            }
            is PendingConfig.NewAction -> if (cfg.type.type == ActionType.SHOW_MENU) {
                ShowMenuConfigDialog(
                    initialTitle = "",
                    initialOptions = listOf("", ""),
                    onConfirm = { title, options ->
                        val base = f.actions.size
                        val menuId = UUID.randomUUID().toString()
                        val texts = options.map { it.text }
                        val optionsJson = Json.encodeToString(texts)
                        val block = listOf(
                            Action(menuId, ActionType.SHOW_MENU, mapOf("title" to title, "options" to optionsJson), base, true),
                        ) + texts.mapIndexed { i, opt ->
                            Action(UUID.randomUUID().toString(), ActionType.MENU_CASE, mapOf("option" to opt), base + 1 + i, true)
                        } + Action(UUID.randomUUID().toString(), ActionType.END_MENU, emptyMap(), base + 1 + options.size, true)
                        if (cfg.anchorId != null) vm.addActionsAfter(cfg.anchorId, block)
                        else vm.addActions(block)
                        pendingConfig = null
                    },
                    onDismiss = { pendingConfig = null },
                )
            } else {
                ConfigDialog(
                    title = cfg.type.info(context).label,
                    fields = cfg.type.info(context).fields,
                    initialValues = emptyMap(),
                    availableVariables = flowVariables,
                    onConfirm = { values ->
                        val newAction = cfg.type.toAction(values, f.actions.size)
                        if (cfg.anchorId != null) vm.addActionsAfter(cfg.anchorId, listOf(newAction))
                        else vm.addAction(newAction)
                        pendingConfig = null
                    },
                    onDismiss = { pendingConfig = null },
                )
            }
            is PendingConfig.EditAction -> {
                val action = f.actions.find { it.id == cfg.actionId }
                var editJson by rememberSaveable(cfg.actionId) { mutableStateOf(false) }
                val deleteAction: () -> Unit = {
                    pendingConfig = null
                    if (action != null) {
                        val removed = vm.removeAction(action.id)
                        showDeletedSnackbar(action.kind.info(context).label) { vm.restoreActions(removed) }
                    }
                }
                // A coordinate step has no element to record and no typed config: it gets the plain form.
                val isScreenStep = action != null && action.kind.screen
                when {
                    action == null -> {}
                    !isScreenStep && action.type in RECORDABLE_TARGET_TYPES && !editJson -> TargetDialog(
                        actionId = action.id,
                        title = if (action.type == ActionType.UI_TAP) stringResource(R.string.fd_tap_target_title)
                        else action.type.info(context).label,
                        target = action.recordedTarget(),
                        allowedPackages = f.metadata?.execution?.allowedPackages.orEmpty(),
                        pending = action.origin?.bindingStatus == BindingStatus.NEEDS_BINDING,
                        onSave = {
                            if (action.type == ActionType.UI_TAP) vm.bindTapTarget(action.id, it)
                            else vm.bindTarget(action.id, it)
                        },
                        onDismiss = { pendingConfig = null },
                        onDelete = deleteAction,
                        onEditJson = { editJson = true },
                        onRecordTarget = recordTarget(action),
                        onPreview = previewTarget(action),
                    )
                    !editJson && action.waitTarget() != null -> TargetDialog(
                        actionId = action.id,
                        title = action.type.info(context).label,
                        target = action.waitTarget(),
                        allowedPackages = f.metadata?.execution?.allowedPackages.orEmpty(),
                        pending = false,
                        onSave = { vm.bindWaitTarget(action.id, it) },
                        onDismiss = { pendingConfig = null },
                        onDelete = deleteAction,
                        onEditJson = { editJson = true },
                        onPreview = previewTarget(action),
                    )
                    !isScreenStep && action.type in FlavorGates.TYPED_ACTIONS -> TypedActionDialog(
                        action = action,
                        title = action.type.info(context).label,
                        onSave = { original, config, policy, complete ->
                            vm.saveTypedAction(original, config, policy, complete)
                        },
                        onDismiss = { pendingConfig = null },
                        onDelete = deleteAction,
                        onRecordTarget = recordTarget(action),
                    )
                    action.type == ActionType.SHOW_MENU -> {
                        val currentOptions = action.menuOptions()
                        ShowMenuConfigDialog(
                            initialTitle = action.config["title"] ?: "",
                            initialOptions = currentOptions.ifEmpty { listOf("", "") },
                            onConfirm = { title, options ->
                                vm.syncMenuBlock(action.id, title, options)
                                pendingConfig = null
                            },
                            onDismiss = { pendingConfig = null },
                            onDelete = deleteAction,
                        )
                    }
                    else -> ConfigDialog(
                        title = action.kind.info(context).label,
                        fields = action.kind.info(context).fields + listOfNotNull(
                            // An end or a menu branch goes when its block does, not on its own.
                            ConfigField.InfoText(
                                "_block_marker_info",
                                stringResource(R.string.cfg_info_note_label),
                                stringResource(R.string.fd_marker_note),
                            ).takeUnless { f.canDelete(action.id) },
                        ),
                        initialValues = action.config,
                        availableVariables = flowVariables,
                        onConfirm = { values ->
                            val fields = if (isScreenStep) ScreenGestures.complete(action.type.name, values) else values
                            val updated = action.withTextFields(fields)
                            if (f.duplicatesOption(updated)) {
                                scope.launch {
                                    snackbarHostState.showSnackbar(resources.getString(R.string.fd_menu_duplicate))
                                }
                            } else {
                                vm.updateAction(updated)
                            }
                            pendingConfig = null
                        },
                        onDismiss = { pendingConfig = null },
                        onDelete = deleteAction.takeIf { f.canDelete(action.id) },
                        isNew = false,
                    )
                }
            }
        }
    }

    editingVariable?.let { variable ->
        VariableDialog(
            variable = variable,
            existingNames = f.variables.map { it.name },
            producedNames = flowVariables,
            onConfirm = { updated ->
                vm.saveVariable(originalName = variable.name.ifBlank { null }, variable = updated)
                editingVariable = null
            },
            onDismiss = { editingVariable = null },
            // A new variable has nothing to delete yet; cancelling is the way out.
            onDelete = if (variable.name.isBlank()) null else {
                {
                    editingVariable = null
                    vm.removeVariable(variable.name)
                    showDeletedSnackbar(variable.name) { vm.saveVariable(null, variable) }
                }
            },
        )
    }

    if (showIconPicker) {
        FlowIconPickerDialog(
            initialIcon = f.icon,
            initialColor = f.iconColor,
            onConfirm = { icon, color ->
                vm.setIcon(icon, color)
                showIconPicker = false
            },
            onDismiss = { showIconPicker = false },
        )
    }

    if (showRenameDialog) {
        EditFlowDialog(
            initialName = f.name,
            initialDescription = f.description,
            initialIcon = f.icon,
            initialIconColor = f.iconColor,
            onConfirm = { name, desc, icon, color ->
                vm.updateDetails(name, desc, icon, color)
                showRenameDialog = false
            },
            onDismiss = { showRenameDialog = false },
        )
    }
}

@Composable
private fun FlowControlsBar(
    enabled: Boolean,
    isRunning: Boolean,
    onToggle: (Boolean) -> Unit,
    onShare: () -> Unit,
    onEditWithAi: (() -> Unit)?,
    runPhase: RunPhase?,
    onPauseOrResume: () -> Unit,
    onRun: () -> Unit,
    onStop: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            // Apart from both the page and the tiles it floats over: darker than the white tiles
            // in light, lighter than the dark tiles in dark. surfaceContainer was the tiles' own
            // colour, which left only the shadow to tell the bar from the row beneath it.
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            shadowElevation = 8.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlowEnabledCapsule(
                    enabled = enabled,
                    onClick = { onToggle(!enabled) },
                )
                Spacer(Modifier.weight(1f))
                IconButton(onClick = onShare) {
                    Icon(Icons.Outlined.Share, contentDescription = stringResource(R.string.fd_export))
                }
                // Hands this flow to the AI chat as context so the user can ask for changes
                // in words. Same gradient-tinted mark as the AI entry in the Flows list's FAB menu.
                if (onEditWithAi != null) {
                    IconButton(onClick = onEditWithAi) {
                        Icon(
                            Icons.Outlined.AutoAwesome,
                            contentDescription = stringResource(R.string.fd_edit_with_ai),
                            tint = Color.White,
                            modifier = Modifier.aiGradientTint(),
                        )
                    }
                }
                if (runPhase == RunPhase.RUNNING || runPhase == RunPhase.PAUSED || runPhase == RunPhase.WAITING_USER) {
                    val pausing = runPhase == RunPhase.RUNNING
                    // An icon like the stop button beside it; the word is what a screen reader says.
                    FilledTonalIconButton(onClick = onPauseOrResume) {
                        Icon(
                            imageVector = if (pausing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = stringResource(
                                if (pausing) R.string.run_control_pause else R.string.run_control_resume,
                            ),
                        )
                    }
                }
                Spacer(Modifier.width(4.dp))
                // The icon already crossfades; animate the container/content colors on the
                // effects token too so run ↔ stop doesn't hard-swap the button color.
                val runContainer by animateColorAsState(
                    targetValue = if (isRunning) MaterialTheme.colorScheme.errorContainer
                        else MaterialTheme.colorScheme.primary,
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "run_container",
                )
                val runContent by animateColorAsState(
                    targetValue = if (isRunning) MaterialTheme.colorScheme.onErrorContainer
                        else MaterialTheme.colorScheme.onPrimary,
                    animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                    label = "run_content",
                )
                FilledIconButton(
                    onClick = if (isRunning) onStop else onRun,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = runContainer,
                        contentColor = runContent,
                    ),
                ) {
                    AnimatedContent(
                        targetState = isRunning,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        label = "play_stop",
                    ) { running ->
                        Icon(
                            imageVector = if (running) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                            contentDescription = if (running) stringResource(R.string.fd_stop_flow) else stringResource(R.string.fd_run_flow),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FlowEnabledCapsule(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (enabled)
        MaterialTheme.colorScheme.primaryContainer
    else
        MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (enabled)
        MaterialTheme.colorScheme.onPrimaryContainer
    else
        MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = modifier.animateContentSize(
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Icon(
                imageVector = if (enabled) Icons.Filled.Bolt else Icons.Outlined.Bolt,
                contentDescription = if (enabled) stringResource(R.string.fd_disable_flow) else stringResource(R.string.fd_enable_flow),
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (enabled) stringResource(R.string.fd_enabled) else stringResource(R.string.fd_disabled),
                // includeFontPadding's default top/bottom padding is asymmetric, so the
                // glyphs sit visibly low within the line box even though the Row already
                // centers the Text's own bounds against the Icon.
                style = MaterialTheme.typography.labelMedium.copy(
                    lineHeightStyle = LineHeightStyle(
                        alignment = LineHeightStyle.Alignment.Center,
                        trim = LineHeightStyle.Trim.Both,
                    ),
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                ),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// M3 Expressive ButtonGroup — ANY / ALL trigger logic toggle (E3)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TriggerLogicToggle(
    logic: TriggerLogic,
    onSelect: (TriggerLogic) -> Unit,
) {
    // stringResource must be resolved here: ButtonGroup's content scope is not @Composable.
    val anyLabel = stringResource(R.string.fd_logic_any)
    val allLabel = stringResource(R.string.fd_logic_all)
    ButtonGroup(overflowIndicator = {}) {
        toggleableItem(
            checked = logic == TriggerLogic.ANY,
            onCheckedChange = { onSelect(TriggerLogic.ANY) },
            label = anyLabel,
        )
        toggleableItem(
            checked = logic == TriggerLogic.ALL,
            onCheckedChange = { onSelect(TriggerLogic.ALL) },
            label = allLabel,
        )
    }
}

// ---------------------------------------------------------------------------
// Sealed state for pending config dialogs
// ---------------------------------------------------------------------------

/** Block-marker types whose row offers a "+" to insert an action inside the branch. */
private val branchStartTypes = setOf(
    ActionType.MENU_CASE,
    ActionType.IF_BLOCK,
    ActionType.ELSE_BLOCK,
    ActionType.REPEAT_BLOCK,
)

private sealed class PendingConfig {
    data class NewTrigger(val type: TriggerType) : PendingConfig()
    data class EditTrigger(val triggerId: String) : PendingConfig()
    data class NewCondition(val type: ConditionType) : PendingConfig()
    data class EditCondition(val conditionId: String) : PendingConfig()
    /** [anchorId] non-null = insert the new action right after that row (branch insert). */
    data class NewAction(val type: ActionKind, val anchorId: String? = null) : PendingConfig()
    data class EditAction(val actionId: String) : PendingConfig()
}

/**
 * Serialises [PendingConfig] as `[kind, payload]` so an open config dialog survives
 * rotation/process death. Edit variants hold only the id; the live Trigger/Action is
 * re-resolved from the flow when the dialog is (re)composed.
 */
private val PendingConfigSaver = listSaver<PendingConfig?, String>(
    save = { cfg ->
        when (cfg) {
            null -> emptyList()
            is PendingConfig.NewTrigger -> listOf("new_trigger", cfg.type.name)
            is PendingConfig.EditTrigger -> listOf("edit_trigger", cfg.triggerId)
            is PendingConfig.NewCondition -> listOf("new_condition", cfg.type.name)
            is PendingConfig.EditCondition -> listOf("edit_condition", cfg.conditionId)
            is PendingConfig.NewAction -> listOf("new_action", cfg.type.type.name, cfg.anchorId ?: "", cfg.type.screen.toString())
            is PendingConfig.EditAction -> listOf("edit_action", cfg.actionId)
        }
    },
    restore = { saved ->
        val payload = saved.getOrNull(1)
        when {
            payload == null -> null
            saved[0] == "new_trigger" -> runCatching { PendingConfig.NewTrigger(TriggerType.valueOf(payload)) }.getOrNull()
            saved[0] == "edit_trigger" -> PendingConfig.EditTrigger(payload)
            saved[0] == "new_condition" -> runCatching { PendingConfig.NewCondition(ConditionType.valueOf(payload)) }.getOrNull()
            saved[0] == "edit_condition" -> PendingConfig.EditCondition(payload)
            saved[0] == "new_action" -> runCatching {
                PendingConfig.NewAction(
                    ActionKind(ActionType.valueOf(payload), screen = saved.getOrNull(3).toBoolean()),
                    anchorId = saved.getOrNull(2)?.takeIf { it.isNotEmpty() },
                )
            }.getOrNull()
            saved[0] == "edit_action" -> PendingConfig.EditAction(payload)
            else -> null
        }
    },
)

/** Saves the open variable editor (blank name = "new variable" sentinel) across rotation. */
private val EditingVariableSaver = listSaver<Variable?, String>(
    save = { v -> if (v == null) emptyList() else listOf(v.name, v.type.name, v.defaultValue) },
    restore = { saved ->
        if (saved.size < 3) null
        else Variable(
            name = saved[0],
            type = runCatching { VariableType.valueOf(saved[1]) }.getOrDefault(VariableType.STRING),
            defaultValue = saved[2],
        )
    },
)
