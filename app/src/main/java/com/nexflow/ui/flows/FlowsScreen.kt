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

import com.nexflow.prefs.OnboardingPrefs
import com.nexflow.share.acceptsShare
import com.nexflow.share.RunShareSheet
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.ui.common.FlowMatch
import com.nexflow.ui.common.FlowSearch
import com.nexflow.ui.common.RecordingIntroDialog
import com.nexflow.ui.common.rememberFlowSearchIndex
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Delete
import android.widget.Toast
import com.nexflow.service.FlowRecorder
import com.nexflow.data.askedVariables
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberTooltipState
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.RichTooltip
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.window.core.layout.WindowSizeClass
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.event.ImportEventSource
import com.nexflow.event.ImportPayload
import com.nexflow.permissions.PermissionReminder
import com.nexflow.prefs.ServiceEnabledPrefs
import com.nexflow.prefs.UpgradeNoticePrefs
import com.nexflow.prefs.BackupPrefs
import com.nexflow.data.backup.BackupRequests
import com.nexflow.ui.common.FlowIcons
import com.nexflow.ui.common.PermissionSetupDialogs
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsSwitch
import com.nexflow.ui.flows.detail.config.info
import com.nexflow.service.FlowExecutionService
import com.nexflow.service.RunningFlow
import com.nexflow.ui.flowimport.ImportReviewHost
import com.nexflow.ui.flowimport.ImportViewModel
import com.nexflow.ui.update.UpdateAvailableBanner
import com.nexflow.ui.update.UpdateViewModel
import com.nexflow.ui.update.openUpdate
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding

/** Fewer than this is quicker to make again than to restore. */
private const val BACKUP_HINT_FLOWS = 3

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun FlowsScreen(
    vm: FlowsViewModel = hiltViewModel(),
    importVm: ImportViewModel = hiltViewModel(),
    updateVm: UpdateViewModel = hiltViewModel(),
    /** [focusItemId] opens that trigger/condition/action's settings on arrival. */
    onFlowClick: (flowId: String, focusItemId: String?) -> Unit = { _, _ -> },
    onAiClick: () -> Unit = {},
    onStoreClick: () -> Unit = {},
) {
    val flows by vm.flows.collectAsState()
    val updateBanner by updateVm.banner.collectAsState()
    val flowsLoaded by vm.loaded.collectAsState()
    // Read only once the flows are in: opening the database is what runs the conversion.
    var upgradedFlows by remember { mutableIntStateOf(0) }
    val flowsMissingPermissions by vm.flowsMissingPermissions.collectAsState()
    val runningFlows by vm.runningFlows.collectAsState()
    // What the indicators actually show: the live set, with each flow held on screen long
    // enough to be read. Everything below reads this rather than `runningFlows` directly, so
    // the card badge and the status popup never disagree.
    val heldRunning = rememberHeldRunning(runningFlows)
    val heldRunningIds = remember(heldRunning) { heldRunning.mapTo(mutableSetOf()) { it.id } }
    var showCreateDialog by rememberSaveable { mutableStateOf(false) }
    var explainRecording by rememberSaveable { mutableStateOf(false) }
    var permissionReminder by remember { mutableStateOf<PermissionReminder?>(null) }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyGridState()
    FollowNewTop(listState, flows.firstOrNull()?.id)
    // Phone in landscape: the compact-height window size class (< 480dp tall). Decides both the
    // FAB's size and the list's gutter.
    val compactHeight = !currentWindowAdaptiveInfo().windowSizeClass
        .isHeightAtLeastBreakpoint(WindowSizeClass.HEIGHT_DP_MEDIUM_LOWER_BOUND)
    val context = LocalContext.current
    LaunchedEffect(flowsLoaded) { if (flowsLoaded) upgradedFlows = UpgradeNoticePrefs.get(context) }
    // Read again every time the page is shown, so it goes once a backup has been made.
    var backupHint by remember {
        mutableStateOf(BackupPrefs.lastBackup(context) == null && !BackupPrefs.hintDismissed(context))
    }
    val resources = LocalResources.current
    var fabMenuExpanded by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Captured here: AnimatedContent's transitionSpec lambda is not composable.
    val contentFade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()

    val serviceRunning by FlowExecutionService.running.collectAsState()
    // null = 無提示, true = 已啟動, false = 已關閉
    var serviceNotification by remember { mutableStateOf<Boolean?>(null) }
    var isInitialServiceState by remember { mutableStateOf(true) }
    LaunchedEffect(serviceRunning) {
        if (isInitialServiceState) {
            isInitialServiceState = false
            return@LaunchedEffect
        }
        serviceNotification = serviceRunning
        delay(3000L)
        serviceNotification = null
    }

    val filePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        importVm.importDocument(context.contentResolver, uri)
    }

    // Content arriving from an external app (shared JSON / opened .flow file) must NOT be
    // imported silently — a malicious file could otherwise install a flow without the user's
    // knowledge. Hold it and require explicit confirmation. (Imported flows are also always
    // created disabled; see ImportViewModel.)
    var pendingExternalImport by remember { mutableStateOf<ImportPayload?>(null) }
    val pendingImport by ImportEventSource.pendingContent.collectAsState()
    LaunchedEffect(pendingImport) {
        val content = pendingImport ?: return@LaunchedEffect
        pendingExternalImport = content
        ImportEventSource.clear()
    }

    pendingExternalImport?.let { payload ->
        AlertDialog(
            onDismissRequest = { pendingExternalImport = null },
            title = { Text(stringResource(R.string.flows_import_flow_q)) },
            text = {
                Text(stringResource(R.string.flows_import_external_warning))
            },
            confirmButton = {
                TextButton(onClick = {
                    when (payload) {
                        is ImportPayload.Document -> importVm.importDocument(context.contentResolver, payload.uri)
                        is ImportPayload.Text -> importVm.importAuto(payload.content)
                    }
                    pendingExternalImport = null
                }) { Text(stringResource(R.string.action_import)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalImport = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }

    LaunchedEffect(vm) {
        vm.navigateToFlow.collect { flowId ->
            showCreateDialog = false
            onFlowClick(flowId, null)
        }
    }

    // Manual runs of a flow with asked-for variables go through the question dialog first.
    var askBeforeRun by remember { mutableStateOf<Flow?>(null) }
    // Then, for a flow that takes a share, the sheet for what it would have been shared.
    var shareBeforeRun by remember { mutableStateOf<Pair<Flow, Map<String, String>>?>(null) }
    val runAnswered: (Flow, Map<String, String>) -> Unit = { flow, answers ->
        if (flow.acceptsShare) {
            shareBeforeRun = flow to answers
        } else {
            vm.runFlow(flow.id, answers)
            scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.flows_running, flow.name)) }
        }
    }
    shareBeforeRun?.let { (sharing, answers) ->
        RunShareSheet(
            flow = sharing,
            onRun = { variables ->
                shareBeforeRun = null
                vm.runFlow(sharing.id, answers, variables)
                scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.flows_running, sharing.name)) }
            },
            onDismiss = { shareBeforeRun = null },
        )
    }
    askBeforeRun?.let { asking ->
        AskVariablesDialog(
            flow = asking,
            onRun = { answers ->
                askBeforeRun = null
                runAnswered(asking, answers)
            },
            onDismiss = { askBeforeRun = null },
        )
    }

    // Deleting is immediate with an Undo; Undo also brings back the variables that went with it.
    val deleteWithUndo: (Flow, List<GlobalVariable>) -> Unit = { flow, variables ->
        vm.deleteFlow(flow.id, variables)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = resources.getString(R.string.snackbar_deleted, flow.name),
                actionLabel = resources.getString(R.string.action_undo),
                duration = SnackbarDuration.Long,
            )
            if (result == SnackbarResult.ActionPerformed) vm.restoreFlow(flow, variables)
        }
    }
    // A store flow that created variables nothing else uses asks whether to take them along.
    val storeFlowIds by vm.storeFlowIds.collectAsState()
    var askDelete by remember { mutableStateOf<Pair<Flow, List<GlobalVariable>>?>(null) }
    askDelete?.let { (flow, owned) ->
        StoreDeleteDialog(
            flowName = flow.name,
            variableNames = owned.map { it.name },
            onDelete = { also ->
                askDelete = null
                deleteWithUndo(flow, if (also) owned else emptyList())
            },
            onDismiss = { askDelete = null },
        )
    }

    // A finished recording lands here: open the flow it produced so the user can review and run it.
    val recorder = remember(context) { FlowRecorder.from(context) }
    val recording by recorder.state.collectAsState()
    val startRecording = {
        if (recorder.start()) {
            Toast.makeText(context, R.string.recording_started, Toast.LENGTH_LONG).show()
            // Out of the way, so the user can open the app to automate.
            (context as? android.app.Activity)?.moveTaskToBack(true)
        } else {
            Toast.makeText(context, R.string.recording_unavailable, Toast.LENGTH_LONG).show()
        }
        Unit
    }
    val unboundText = pluralStringResource(R.plurals.recording_unbound, recording.unbound, recording.unbound)
    LaunchedEffect(recording.savedFlowId, recording.failed) {
        val saved = recording.savedFlowId
        if (saved == null && !recording.failed) return@LaunchedEffect
        val unbound = recording.unbound
        recorder.consumeSaved()
        if (saved != null) {
            onFlowClick(saved, null)
            if (unbound > 0) Toast.makeText(context, unboundText, Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(context, R.string.recording_failed, Toast.LENGTH_LONG).show()
        }
    }

    val permissionSetup by vm.permissionSetup.collectAsState()

    LaunchedEffect(vm) {
        vm.permissionReminder.collect { permissionReminder = it }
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
    // Corrects the "running…" snackbar shown on tap when the flow's conditions held it back.
    LaunchedEffect(vm) {
        vm.runSkipped.collect { message ->
            snackbarHostState.showSnackbar(resources.getString(message))
        }
    }

    // Re-check permission warnings each time the screen resumes — the user may have just
    // returned from system Settings after granting (or revoking) a permission. (The wizard
    // itself advances on resume inside PermissionSetupDialogs.)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.refreshPermissionWarnings()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Before the menu's own handler, so an open menu is what back closes first.
    val filter = rememberFlowListFilter(flows, rememberFlowSearchIndex(flows))
    BackHandler(enabled = fabMenuExpanded) { fabMenuExpanded = false }

    // Banners wait while a filter is on: the results belong right under the chips.
    val filtering = filter.matches != null
    TopOnFilterChange(listState, filtering)

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        // The same page and bar as the Settings and Logs tabs, so switching tabs does not
        // change the background under the bottom bar.
        containerColor = SettingsDefaults.pageColor,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            FlowsTopBar(
                filter = filter,
                scrollBehavior = scrollBehavior,
                onFilterChanged = { listState.requestScrollToItem(0) },
                onSearchToggled = { fabMenuExpanded = false },
                actions = {
                    ServiceCapsule(
                        running = serviceRunning,
                        notification = serviceNotification,
                        runningFlows = heldRunning,
                        onClick = {
                            // The capsule is the persistent master switch: remember the choice
                            // so reopening the app / rebooting doesn't override it.
                            if (serviceRunning) {
                                ServiceEnabledPrefs.set(context, false)
                                FlowExecutionService.stop(context)
                            } else {
                                ServiceEnabledPrefs.set(context, true)
                                FlowExecutionService.start(context)
                            }
                        },
                    )
                },
            )
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
        // Crossfade empty state ↔ list. targetState is the list itself with an isEmpty
        // contentKey: the outgoing branch keeps its captured items, so deleting the last
        // flow fades the card out instead of blanking it before the transition.
        AnimatedContent(
            targetState = flows,
            contentKey = { it.isEmpty() },
            transitionSpec = { fadeIn(contentFade) togetherWith fadeOut(contentFade) },
            label = "flows_content",
        ) { currentFlows ->
        // Master switch off ⇒ triggers won't fire no matter what the per-flow switches say;
        // surface that state prominently with a one-tap way back on.
        val startService = {
            ServiceEnabledPrefs.set(context, true)
            FlowExecutionService.start(context)
        }
        if (currentFlows.isEmpty()) {
            Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.align(Alignment.TopCenter),
                ) {
                    if (!serviceRunning) ServiceOffBanner(onStart = startService)
                    updateBanner?.let { update ->
                        UpdateAvailableBanner(
                            info = update,
                            onUpdate = { openUpdate(context, update) },
                            onSkip = { updateVm.skip(update) },
                        )
                    }
                }
                // Not before the flows have been read: an empty list is also what the page
                // starts from, and "No flows yet" would flash on every launch.
                if (flowsLoaded) EmptyFlowsContent(onAi = onAiClick, modifier = Modifier.fillMaxSize())
            }
        } else {
            // Phone in landscape: the screen is too short for the FAB to sit below the first
            // card, and the cards run to the right edge — so the FAB lands on the first card's
            // switch before anything has scrolled. A gutter the FAB's width on that side keeps
            // the cards out from under it. Upright, the FAB only overlaps the list's end, which
            // the spacer at the bottom already scrolls clear.
            val layoutDirection = LocalLayoutDirection.current
            val startPadding = innerPadding.calculateStartPadding(layoutDirection)
            val endPadding = innerPadding.calculateEndPadding(layoutDirection) +
                if (compactHeight) FabGutter else 0.dp
            BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
                // Two cards a row on an unfolded foldable, a tablet or a phone on its side.
                val columns = flowColumns(maxWidth - startPadding - endPadding, LocalDensity.current.fontScale)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = listState,
                    contentPadding = PaddingValues(
                        start = startPadding,
                        // A step below the large title, so the first card (or the service-off banner)
                        // does not sit against it.
                        top = innerPadding.calculateTopPadding() + 8.dp,
                        end = endPadding,
                        bottom = innerPadding.calculateBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    if (!filtering && !serviceRunning) {
                        item(key = "service_off_banner", span = { GridItemSpan(maxLineSpan) }) {
                            ServiceOffBanner(
                                onStart = startService,
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    if (!filtering && upgradedFlows > 0) {
                        item(key = "upgrade_notice", span = { GridItemSpan(maxLineSpan) }) {
                            UpgradeNoticeBanner(
                                count = upgradedFlows,
                                onBackup = BackupRequests::requestExport,
                                onDismiss = {
                                    UpgradeNoticePrefs.set(context, 0)
                                    upgradedFlows = 0
                                },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    // Not on top of the upgrade notice, which offers the same button.
                    if (!filtering && backupHint && upgradedFlows == 0 && currentFlows.size >= BACKUP_HINT_FLOWS) {
                        item(key = "backup_hint", span = { GridItemSpan(maxLineSpan) }) {
                            BackupHintBanner(
                                onBackup = BackupRequests::requestExport,
                                onDismiss = {
                                    BackupPrefs.dismissHint(context)
                                    backupHint = false
                                },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    updateBanner?.takeIf { !filtering }?.let { update ->
                        item(key = "update_banner", span = { GridItemSpan(maxLineSpan) }) {
                            UpdateAvailableBanner(
                                info = update,
                                onUpdate = { openUpdate(context, update) },
                                onSkip = { updateVm.skip(update) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                    val matches = filter.matches
                    if (matches != null && matches.isEmpty()) {
                        item(key = "no_matches", span = { GridItemSpan(maxLineSpan) }) {
                            NoMatchingFlows(onClear = filter.state::clear, modifier = Modifier.animateItem())
                        }
                    }
                    itemsIndexed(matches ?: currentFlows.map { FlowMatch(it) }, key = { _, it -> it.flow.id }) { index, match ->
                        val flow = match.flow
                        var lastRunMs by remember { mutableLongStateOf(0L) }
                        // positionalThreshold is left at the spec default (56dp) — the previous 15%
                        // fraction made accidental swipes delete flows. Deletion is also recoverable
                        // via the snackbar's Undo action below.
                        val dismissState = rememberSwipeToDismissBoxState(
                            confirmValueChange = { value ->
                                when (value) {
                                    SwipeToDismissBoxValue.StartToEnd -> {
                                        val now = System.currentTimeMillis()
                                        if (now - lastRunMs > 500L) {
                                            lastRunMs = now
                                            if (flow.askedVariables.isNotEmpty()) {
                                                askBeforeRun = flow
                                            } else {
                                                runAnswered(flow, emptyMap())
                                            }
                                        }
                                        false
                                    }
                                    SwipeToDismissBoxValue.EndToStart -> if (flow.id in storeFlowIds) {
                                        // Needs a lookup, so the row stays until it is answered.
                                        scope.launch {
                                            val owned = vm.ownedVariables(flow.id)
                                            if (owned.isEmpty()) deleteWithUndo(flow, emptyList()) else askDelete = flow to owned
                                        }
                                        false
                                    } else {
                                        deleteWithUndo(flow, emptyList())
                                        true
                                    }
                                    else -> false
                                }
                            },
                        )
                        // The state is saveable and keyed by flow id, so a row restored via the
                        // snackbar's Undo comes back with its saved *dismissed* value — it would
                        // render as the bare red delete background forever. Animate it back to
                        // Settled: the undone card slides in from the edge. Keyed on the state
                        // instance so it never re-fires mid-delete for a live row.
                        LaunchedEffect(dismissState) {
                            if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
                                dismissState.reset()
                            }
                        }
                        SwipeToDismissBox(
                            state = dismissState,
                            enableDismissFromStartToEnd = true,
                            modifier = Modifier
                                .flowCellPadding(index, columns)
                                .animateItem()
                                // Beside another card, a swiped one stays in its own cell.
                                .then(if (columns > 1) Modifier.clip(MaterialTheme.shapes.medium) else Modifier),
                            backgroundContent = {
                                when (dismissState.dismissDirection) {
                                    SwipeToDismissBoxValue.StartToEnd -> Icon(
                                        Icons.Filled.PlayArrow,
                                        contentDescription = stringResource(R.string.action_run),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(MaterialTheme.shapes.medium)
                                            .background(MaterialTheme.colorScheme.primaryContainer)
                                            .wrapContentSize(Alignment.CenterStart)
                                            .padding(horizontal = 24.dp),
                                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    SwipeToDismissBoxValue.EndToStart -> Icon(
                                        Icons.Outlined.Delete,
                                        contentDescription = stringResource(R.string.action_delete),
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(MaterialTheme.shapes.medium)
                                            .background(MaterialTheme.colorScheme.errorContainer)
                                            .wrapContentSize(Alignment.CenterEnd)
                                            .padding(horizontal = 24.dp),
                                        tint = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                    SwipeToDismissBoxValue.Settled -> {}
                                }
                            },
                        ) {
                            FlowCard(
                                flow = flow,
                                permissionWarning = flow.id in flowsMissingPermissions,
                                running = flow.id in heldRunningIds,
                                onClick = { onFlowClick(flow.id, null) },
                                onToggle = { vm.toggleEnabled(flow.id, it) },
                                onRun = {
                                    if (flow.askedVariables.isNotEmpty()) askBeforeRun = flow else runAnswered(flow, emptyMap())
                                },
                                onWarningClick = { vm.showMissingPermissions(flow.id) },
                                matchReason = match.reason,
                                firstTrigger = filter.state.type,
                            )
                        }
                    }
                    // Clears the FAB, or the keyboard (which covers the FAB) when that is taller.
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Spacer(Modifier.heightIn(min = 128.dp).windowInsetsBottomHeight(WindowInsets.ime))
                    }
                }
            }
        }
        }

        // Official M3 placement: the FAB menu lives in a full-size Box and aligns itself
        // BottomEnd, handling its own 16dp edge spacing internally (per the FAB-menu spec).
        // padding(innerPadding) keeps the collapsed "x" clear of the system nav bar.
        FlowsFabMenu(
            expanded = fabMenuExpanded,
            onExpandedChange = { fabMenuExpanded = it },
            compactHeight = compactHeight,
            recordingAvailable = recording.available,
            onStore = onStoreClick,
            onImport = { filePicker.launch(arrayOf("*/*")) },
            onRecord = {
                if (OnboardingPrefs.isRecordingExplained(context)) startRecording() else explainRecording = true
            },
            onNewFlow = { showCreateDialog = true },
            onAi = onAiClick,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(innerPadding),
        )
        }
    }

    ImportReviewHost(importVm, onOpenItem = onFlowClick)

    if (explainRecording) {
        RecordingIntroDialog(
            onStart = {
                explainRecording = false
                OnboardingPrefs.setRecordingExplained(context)
                startRecording()
            },
            onDismiss = { explainRecording = false },
        )
    }

    // Shared permission UI: reminder dialog + step-by-step wizard + bg-location disclosure.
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

    if (showCreateDialog) {
        CreateFlowDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name, desc ->
                vm.createFlow(name, desc)
                showCreateDialog = false
            },
        )
    }
}

/**
 * The master switch, and — on a long press — the app's answer to "what is running right now?".
 *
 * @param runningFlows what the popup lists; the capsule itself also shows the count as a badge
 *   so the answer is visible without the long press.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ServiceCapsule(
    running: Boolean,
    notification: Boolean?,
    runningFlows: List<RunningFlow>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (running)
        MaterialTheme.colorScheme.primaryContainer
    else
        MaterialTheme.colorScheme.surfaceVariant
    val contentColor = if (running)
        MaterialTheme.colorScheme.onPrimaryContainer
    else
        MaterialTheme.colorScheme.onSurfaceVariant

    val runningPanel = rememberTooltipState(isPersistent = true)
    val scope = rememberCoroutineScope()
    val longPressLabel = stringResource(R.string.flows_running_status)

    // A status readout, not a menu: nothing in it is tappable.
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = {
            RichTooltip(
                // Keeps the panel off the window edge, in line with the cards underneath.
                modifier = Modifier.padding(horizontal = 16.dp),
                title = { Text(stringResource(R.string.flows_running_title)) },
            ) {
                RunningFlowsList(runningFlows)
            }
        },
        state = runningPanel,
        modifier = modifier.padding(end = 8.dp),
        // focusable so the back gesture closes the panel instead of the screen behind it.
        focusable = true,
        // The capsule has its own click and long press; the box must not claim the long press too.
        enableUserInput = false,
    ) {
        Surface(
            shape = CircleShape,
            color = containerColor,
            contentColor = contentColor,
            modifier = Modifier
                // Clip before the click so the ripple stays inside the pill.
                .clip(CircleShape)
                .combinedClickable(
                    onClick = onClick,
                    // combinedClickable performs the long-press haptic itself.
                    onLongClick = { scope.launch { runningPanel.show() } },
                    onLongClickLabel = longPressLabel,
                )
                // Size change = spatial motion; the theme's expressive token keeps the bounce
                // consistent with built-in component motion.
                .animateContentSize(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Icon(
                    imageVector = if (running) Icons.Filled.Bolt else Icons.Outlined.Bolt,
                    contentDescription = if (running) stringResource(R.string.flows_stop_service) else stringResource(R.string.flows_start_service),
                    modifier = Modifier.size(20.dp),
                )
                if (notification != null) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (notification) stringResource(R.string.flows_service_started) else stringResource(R.string.flows_service_stopped),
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
                } else if (runningFlows.isNotEmpty()) {
                    // No service-state label competing for the room: show how many flows are
                    // going, so a background run is visible without opening anything.
                    Spacer(Modifier.width(6.dp))
                    RunningCountBadge(count = runningFlows.size)
                }
            }
        }

    }
}

/** The live count riding on the master-switch capsule. */
@Composable
private fun RunningCountBadge(count: Int, modifier: Modifier = Modifier) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = modifier,
    ) {
        // AnimatedContent, not a plain Text: the number changing under the user's eyes is the
        // whole point, and a hard swap reads as a redraw rather than as something happening.
        AnimatedContent(
            targetState = count,
            transitionSpec = { fadeIn() togetherWith fadeOut() },
            label = "running_count",
        ) { value ->
            Text(
                text = value.toString(),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
            )
        }
    }
}

@Composable
private fun RunningFlowsList(running: List<RunningFlow>) {
    if (running.isEmpty()) {
        Text(stringResource(R.string.flows_running_none))
        return
    }
    Column(
        // Bounded: a burst of concurrent runs scrolls inside the panel instead of
        // growing it past the bottom of the screen.
        modifier = Modifier
            .heightIn(max = 280.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        running.forEach { flow ->
            key(flow.id) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Text(flow.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * [running] with each flow kept in the returned list for at least [minVisibleMs] after its run
 * ends. A flow whose actions take 30ms is a real run the user asked for, but without this its
 * indicator would appear and vanish inside a single frame — indistinguishable from nothing
 * having happened, which is the complaint this whole indicator exists to answer.
 */
@Composable
private fun rememberHeldRunning(
    running: List<RunningFlow>,
    minVisibleMs: Long = 900L,
): List<RunningFlow> {
    // id -> when its indicator first appeared. A snapshot map so reads recompose the callers.
    val shownAt = remember { mutableStateMapOf<String, Long>() }
    val shown = remember { mutableStateMapOf<String, RunningFlow>() }
    // Ids whose run has already ended and that are only still listed to serve out the minimum.
    val expiring = remember { mutableSetOf<String>() }
    val latest by rememberUpdatedState(running)

    // One long-lived collector rather than an effect keyed on `running`: the pending hold timers
    // must survive *other* flows starting and stopping, and a keyed effect would cancel them.
    LaunchedEffect(Unit) {
        snapshotFlow { latest }.collect { flows ->
            val now = System.currentTimeMillis()
            flows.forEach { flow ->
                // A flow that starts again while it is expiring restarts its minimum.
                if (flow.id !in shownAt || expiring.remove(flow.id)) shownAt[flow.id] = now
                shown[flow.id] = flow
            }
            val liveIds = flows.mapTo(mutableSetOf()) { it.id }
            shownAt.keys.toList()
                .filterNot { it in liveIds || it in expiring }
                .forEach { id ->
                    expiring += id
                    launch {
                        val elapsed = now - (shownAt[id] ?: now)
                        if (elapsed < minVisibleMs) delay(minVisibleMs - elapsed)
                        // Still expiring means it never restarted while we were holding it.
                        if (expiring.remove(id)) {
                            shownAt.remove(id)
                            shown.remove(id)
                        }
                    }
                }
        }
    }

    // Oldest first, matching the engine's own ordering.
    return shown.values.sortedBy { it.startedAt }
}

/** Warning banner shown while the automation service (master switch) is stopped. */
@Composable
private fun ServiceOffBanner(onStart: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Icon(
                Icons.Filled.Warning,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.flows_service_off_banner),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onStart) { Text(stringResource(R.string.flows_service_off_action)) }
        }
    }
}

@Composable
internal fun EmptyFlowsContent(onAi: () -> Unit, modifier: Modifier = Modifier) {
    // Drive the bounce ourselves: a bouncy spring overshoots past scale 1.0, and
    // AnimatedVisibility clips that overshoot to the content's settled bounds — cutting off
    // the edges of the text. A graphicsLayer with clip = false lets the scaled-up content
    // draw in full.
    val scale = remember { Animatable(0f) }
    val alpha = remember { Animatable(0f) }
    // Theme motion tokens: scale is spatial (may overshoot), fade is an effect (no bounce).
    val scaleSpec = MaterialTheme.motionScheme.slowSpatialSpec<Float>()
    val alphaSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    LaunchedEffect(Unit) {
        launch { scale.animateTo(1f, scaleSpec) }
        launch { alpha.animateTo(1f, alphaSpec) }
    }

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
                this.alpha = alpha.value
                clip = false
            },
        ) {
            Icon(
                imageVector = Icons.Filled.Bolt,
                contentDescription = null,
                modifier = Modifier.size(72.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
            )
            Spacer(Modifier.height(16.dp))
            Text(stringResource(R.string.flows_empty_title), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.flows_empty_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            // The same entry as the last item of the "+" menu, offered where someone with no
            // flows is looking: describing what you want is the easiest first flow.
            Spacer(Modifier.height(24.dp))
            FilledTonalButton(onClick = onAi) {
                Icon(Icons.Outlined.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.flows_create_with_ai))
            }
        }
    }
}

// internal, not private: app/src/screenshotTest previews this across all four locales and both
// themes — it is the app's densest run of translated text on one surface.
@Composable
internal fun FlowCard(
    flow: Flow,
    permissionWarning: Boolean,
    onClick: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onRun: () -> Unit,
    onWarningClick: () -> Unit,
    modifier: Modifier = Modifier,
    /**
     * Whether this flow is executing right now — from the engine, so a run started by a
     * trigger, a swipe or the widget lights the badge exactly like one started by the Run
     * button. It used to be a three-second timer armed by that button alone, which meant the
     * badge said "started" for runs that never began and stayed dark for every run the user
     * had not tapped for.
     */
    running: Boolean = false,
    /** What a search matched that the card does not otherwise show. */
    matchReason: String? = null,
    /** The trigger type being filtered by: named first, so it is not among the ones left out. */
    firstTrigger: TriggerType? = null,
) {
    Card(
        // A card rather than a segmented tile (a flow has too much on it for one), but in the
        // tiles' colour, so it stands off the page exactly as a settings tile does.
        colors = CardDefaults.cardColors(containerColor = SettingsDefaults.tileColor),
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier
                // A line a search adds or takes away (why this flow matched) grows in.
                .animateContentSize(animationSpec = MaterialTheme.motionScheme.fastSpatialSpec())
                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(end = 12.dp)
                        .size(36.dp)
                        .background(
                            FlowIcons.color(flow.iconColor) ?: MaterialTheme.colorScheme.primary,
                            CircleShape,
                        ),
                ) {
                    Icon(
                        FlowIcons.vector(flow.icon),
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Text(
                    text = flow.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // The card's own click opens the detail screen, so the row can't be the
                // toggleable — give the bare Switch an explicit label for TalkBack instead.
                val switchDesc = stringResource(R.string.flows_flow_switch_desc, flow.name)
                SettingsSwitch(
                    checked = flow.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier
                        .padding(horizontal = 8.dp)
                        .semantics { contentDescription = switchDesc },
                )
            }

            if (flow.description.isNotBlank()) {
                Text(
                    text = flow.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            // Animate the badge in/out so granting a permission doesn't hard-jump the card
            // layout — expand/shrink is spatial, the fade is an effect.
            AnimatedVisibility(
                visible = permissionWarning,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut(),
            ) {
                Surface(
                    onClick = onWarningClick,
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.padding(top = 4.dp, end = 8.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            Icons.Filled.Warning,
                            contentDescription = stringResource(R.string.flows_missing_permission_desc),
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            stringResource(R.string.flows_missing_permission),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            if (matchReason != null) {
                Text(
                    text = stringResource(R.string.flows_matched, matchReason),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(end = 8.dp),
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Plain badges, not chips: they aren't tappable, so an onClick-less Surface
                // keeps TalkBack from announcing a button that does nothing. Labels come from
                // the localized trigger catalog rather than the raw enum name.
                // The badges take what Run leaves and wrap inside it: two long names in a narrow
                // card used to push the button off the row.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    val context = LocalContext.current
                    FlowSearch.cardTriggers(flow.triggers, firstTrigger).forEach { trigger ->
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ) {
                            Text(
                                trigger.type.info(context).label,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                RunCapsule(
                    running = running,
                    onClick = { if (!running) onRun() },
                    modifier = Modifier.padding(end = 8.dp),
                )
            }
        }
    }
}

/** The card's Run button, which doubles as its "this flow is executing" indicator. */
@Composable
private fun RunCapsule(
    running: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (running)
        MaterialTheme.colorScheme.primary
    else
        MaterialTheme.colorScheme.secondaryContainer
    val contentColor = if (running)
        MaterialTheme.colorScheme.onPrimary
    else
        MaterialTheme.colorScheme.onSecondaryContainer

    val runningDesc = stringResource(R.string.flows_flow_running)
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        // Tapping a flow that is already running is a no-op, so stop offering it as a button.
        enabled = !running,
        modifier = modifier.animateContentSize(
            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        ),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            if (running) {
                // A spinner rather than a static "started" icon: the point is that the run is
                // still going, and a frozen glyph cannot say that.
                CircularProgressIndicator(
                    color = LocalContentColor.current,
                    trackColor = Color.Transparent,
                    strokeWidth = 2.dp,
                    modifier = Modifier
                        .size(16.dp)
                        .semantics { contentDescription = runningDesc },
                )
                Spacer(Modifier.width(6.dp))
                Text(runningDesc, style = MaterialTheme.typography.labelMedium)
            } else {
                Icon(
                    imageVector = Icons.Filled.PlayArrow,
                    contentDescription = stringResource(R.string.fd_run_flow),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
    }
}

@Composable
private fun CreateFlowDialog(onDismiss: () -> Unit, onCreate: (String, String) -> Unit) {
    // rememberSaveable: typed text must survive rotation / process death (Core App Quality).
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    val nameFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        delay(100)
        nameFocusRequester.requestFocus()
        keyboardController?.show()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.flows_new_flow)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.field_name)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    modifier = Modifier.fillMaxWidth().focusRequester(nameFocusRequester),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.field_description_optional)) },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name.trim(), description.trim()) },
                enabled = name.isNotBlank(),
            ) { Text(stringResource(R.string.action_create)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/** Room for the baseline 56dp FAB plus the FAB menu's own 16dp edge spacing and a little air. */
private val FabGutter = 56.dp + 16.dp + 8.dp
