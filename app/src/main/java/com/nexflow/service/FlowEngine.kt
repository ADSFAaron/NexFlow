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
package com.nexflow.service

import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import com.nexflow.image.FlowImages
import com.nexflow.trigger.TriggerUnavailableException
import com.nexflow.permissions.FlowPermissionChecker
import android.content.Context
import android.util.Log
import android.widget.Toast
import com.nexflow.R
import com.nexflow.core.automation.condition.ConditionEvaluator
import com.nexflow.core.automation.condition.ConditionGate
import com.nexflow.core.automation.condition.ConditionResult
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.execution.FlowRunScheduler
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.execution.RunControlState
import com.nexflow.core.automation.execution.RunDebugOptions
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.core.automation.execution.ScheduledRun
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.interpreter.InterpreterResult
import com.nexflow.core.automation.interpreter.SlidingWindowRateLimiter
import com.nexflow.core.automation.interpreter.StepReport
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.hasGuardedUiSteps
import com.nexflow.core.automation.model.ExecutionLog
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow as AutomationFlow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.automation.trigger.TriggerEvent
import com.nexflow.core.automation.trigger.TriggerHandler
import com.nexflow.core.automation.trigger.TriggerVariables
import com.nexflow.data.store.SecretMask
import com.nexflow.data.store.FlowSecrets
import com.nexflow.nfc.NfcBackgroundDispatch
import com.nexflow.prefs.DetailedLogPrefs
import com.nexflow.prefs.ExecutionFeedbackPrefs
import com.nexflow.trigger.NfcTagTriggerHandler
import com.nexflow.trigger.OnceTrigger
import com.nexflow.trigger.TimeTriggerScheduler
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import com.nexflow.core.automation.LogText
import com.nexflow.ui.logs.LogMessages

@Singleton
class FlowEngine @Inject constructor(
    private val repository: FlowRepository,
    private val globalVariableRepository: GlobalVariableRepository,
    private val triggerHandlerSet: Set<@JvmSuppressWildcards TriggerHandler>,
    private val actionExecutorSet: Set<@JvmSuppressWildcards ActionExecutor>,
    private val conditionEvaluatorSet: Set<@JvmSuppressWildcards ConditionEvaluator>,
    private val timeTriggerScheduler: TimeTriggerScheduler,
    private val nfcBackgroundDispatch: NfcBackgroundDispatch,
    @param:ApplicationContext private val context: Context,
    // Nullable with a default so engine tests that build FlowEngine by hand need not supply it.
    private val rateLimitNotifier: RateLimitNotifier? = null,
    private val executionJournal: ExecutionJournal? = null,
    // A flow installed from the store has secret values that must not reach the log.
    private val flowSecrets: FlowSecrets? = null,
    // Deletes a run's temporary pictures when it ends.
    private val flowImages: FlowImages? = null,
    private val permissionChecker: FlowPermissionChecker? = null,
) {
    private companion object {
        const val TAG = "FlowEngine"
    }

    private val triggerHandlers = triggerHandlerSet.associateBy { it.supportedType }
    internal fun actionRejection(flow: AutomationFlow, action: Action): String? =
        interpreter.actionRejection(flow, action)

    private val interpreter by lazy {
        FlowInterpreter(
            actionExecutorSet.associateBy { it.supportedType },
            SlidingWindowRateLimiter(onLimited = { flow, category -> rateLimitNotifier?.onLimited(flow, category) }),
        )
    }
    private val conditionGate by lazy { ConditionGate(conditionEvaluatorSet.associateBy { it.supportedType }) }
    private val allTriggersGate = AllTriggersGate()
    private val scheduler = FlowRunScheduler()

    private var engineJob: Job? = null

    /** Flow and reason already written this process, so restarting the engine doesn't repeat it. */
    private val reportedUnavailable = ConcurrentHashMap.newKeySet<Pair<String, String>>()

    private val runningLock = Any()
    private val _runningFlows = MutableStateFlow<List<RunningFlow>>(emptyList())
    private val activeRuns = mutableMapOf<String, ActiveRun>()

    /**
     * The flows executing right now, oldest first — the single source of truth behind every
     * "running" indicator in the app (the list card, the service notification, the status
     * popup). Doubles as the guard that drops overlapping runs of the same flow, so it is
     * never merely a display copy that could drift from what the engine is really doing.
     */
    val runningFlows: StateFlow<List<RunningFlow>> = _runningFlows.asStateFlow()

    fun requestUserRun(
        flowId: String,
        debug: RunDebugOptions = RunDebugOptions(),
        triggerVariables: Map<String, String> = emptyMap(),
    ): Boolean = FlowExecutionService.runFlow(context, flowId, triggerVariables = triggerVariables, debug = debug)

    fun stopAllRuns() {
        val jobs = synchronized(runningLock) { activeRuns.values.map { it.job } }
        jobs.forEach { it.cancel() }
    }

    fun pauseRun(runId: String): Boolean =
        synchronized(runningLock) { activeRuns[runId] }?.run?.control?.requestPause() == true

    fun resumeRun(runId: String): Boolean =
        synchronized(runningLock) { activeRuns[runId] }?.run?.control?.resume() == true

    fun stepRun(runId: String): Boolean =
        synchronized(runningLock) { activeRuns[runId] }?.run?.control?.step() == true

    fun runToAction(runId: String, actionId: String): Boolean {
        val run = synchronized(runningLock) { activeRuns[runId] }?.run ?: return false
        if (run.flow.actions.none { it.id == actionId && it.enabled }) return false
        return run.control?.runTo(actionId) == true
    }

    fun cancelRun(runId: String): Boolean {
        val job = synchronized(runningLock) { activeRuns[runId]?.job } ?: return false
        job.cancel()
        return true
    }

    fun start(scope: CoroutineScope) {
        engineJob = scope.launch {
            executionJournal?.reconcile()
            // TIME triggers are driven by AlarmManager (see TimeTriggerScheduler), not the
            // in-process streams below, so they survive Doze and service death. Keep alarms in
            // sync with the current enabled set on every change.
            launch {
                repository.observeEnabled().collect { enabled ->
                    // A "once" trigger without its moment (older version, import, AI) gets one now,
                    // the first time its flow is seen enabled; see OnceTrigger. Scheduled from the
                    // stamped copy, and saved so the next reschedule finds the same moment.
                    val now = System.currentTimeMillis()
                    val stamped = enabled.map { OnceTrigger.stampMissing(it, now) }
                    stamped.forEachIndexed { i, flow -> if (flow !== enabled[i]) repository.updateTriggers(flow.id, flow.triggers) }
                    timeTriggerScheduler.sync(stamped)
                    // Same idea, different mechanism: claim NFC tag dispatch only while a flow
                    // could use a tag, so a user with no NFC flow never intercepts one.
                    nfcBackgroundDispatch.sync(enabled)
                }
            }

            // One subscription per trigger, added and removed individually as the enabled flows
            // change. Rebuilding them all on every change used to have three costs: every run in
            // progress was cancelled with them (they were children of the rebuilt scope); every
            // sticky trigger fired again, because re-registering a receiver redelivers the
            // current Wi-Fi/headset/battery state and re-adding a geofence reports being inside
            // it; and an event arriving during the rebuild was lost. Editing only a flow's actions
            // also counted as a change, because the list is ordered by updated_at.
            // TIME is excluded — handled by AlarmManager above.
            val engineScope = this
            launch {
                val subscriptions = HashMap<TriggerKey, Job>()
                repository.observeEnabled().collect { flows ->
                    val wanted = flows.flatMapTo(HashSet()) { flow ->
                        flow.triggers.filter { it.type != TriggerType.TIME }.map { TriggerKey(flow.id, it) }
                    }
                    (subscriptions.keys - wanted).forEach { subscriptions.remove(it)?.cancel() }
                    (wanted - subscriptions.keys).forEach { key ->
                        subscriptions[key] = launch { subscribe(key, runScope = engineScope) }
                    }
                }
            }
        }
    }

    /**
     * Listens to one trigger for as long as it is wanted. Runs are started in [runScope], the
     * engine's own scope, so they outlive this subscription: a run belongs to the engine, not to
     * the trigger that happened to start it.
     */
    private suspend fun subscribe(key: TriggerKey, runScope: CoroutineScope) {
        val handler = triggerHandlers[key.trigger.type] ?: return
        // Most handlers can't tell that they will never hear anything: the receiver or service
        // that would feed them simply stays silent without the permission.
        val blocked = reportMissingPermissions(key)
        handler.observe(key.trigger)
            // Isolate per-trigger failures: a handler that errors (e.g. geofence registration
            // failing) must not take the engine — and every other trigger — down with it.
            // Record it for the user; that one stream just ends.
            .catch { e ->
                if (e is CancellationException) throw e
                Log.w(TAG, "Trigger ${key.trigger.type} for flow ${key.flowId} failed; stream stopped", e)
                if (!blocked) {
                    val reason = (e as? TriggerUnavailableException)?.reason
                        ?: LogText.of("trigger_failed", e.message)
                    reportUnavailable(key.flowId, reason)
                }
            }
            .collect { event ->
                // The freshest flow is re-fetched when the trigger fires, so action edits take
                // effect without needing to re-subscribe.
                runScope.launch {
                    runFlowById(
                        flowId = key.flowId,
                        triggerVariables = triggerVariables(key.trigger.type, event),
                        triggerId = key.trigger.id,
                    )
                }
            }
    }

    /** @return true if something this trigger needs is missing, after recording what. */
    private suspend fun reportMissingPermissions(key: TriggerKey): Boolean {
        val checker = permissionChecker ?: return false
        val flow = repository.getById(key.flowId) ?: return false
        val missing = checker.missingPermissions(
            flow.copy(triggers = listOf(key.trigger), conditions = emptyList(), actions = emptyList()),
        )
        if (missing.isEmpty()) return false
        reportUnavailable(key.flowId, LogText.of("trigger_no_permission", missing.joinToString { it.label }))
        return true
    }

    /** A trigger that will not fire leaves no run behind, so say so in the log. */
    private suspend fun reportUnavailable(flowId: String, reason: String) {
        if (!reportedUnavailable.add(flowId to reason)) return
        repository.saveExecutionLog(
            ExecutionLog(
                id = UUID.randomUUID().toString(),
                flowId = flowId,
                triggeredAt = System.currentTimeMillis(),
                status = ExecutionStatus.FAIL,
                errorMessage = reason,
                executionDurationMs = 0,
            ),
            steps = emptyList(),
        )
    }

    fun stop() {
        engineJob?.cancel()
        engineJob = null
        // Automation is off, so a tag has nothing to start. Hand dispatch back rather than
        // swallowing taps that would do nothing.
        nfcBackgroundDispatch.disable()
        // Half-finished ALL combinations belong to the session that started them.
        allTriggersGate.clear()
    }

    /**
     * Directly execute a flow by ID — used by the manual Run button and alarm/tile/widget runs.
     *
     * @param triggerVariables what the caller knows about the event behind this run, exposed to
     *   the flow as `{{trigger.x}}`. A manual run passes nothing but the type.
     * @param triggerId the trigger this run came from, when there is one (the TIME alarm knows
     *   its own). Only a run attributable to a trigger takes part in [TriggerLogic.ALL]; a manual
     *   run means "run now", not "record one part of a combination".
     * @return how the run ended, or null when it never started (flow deleted, the same flow is
     *   already running, or ALL is still waiting for the flow's other triggers). Conditions apply
     *   to a manual run like any other, so the caller can tell the user why tapping Run appeared
     *   to do nothing.
     */
    suspend fun runNow(
        flowId: String,
        triggerVariables: Map<String, String> = emptyMap(),
        triggerId: String? = null,
        debug: RunDebugOptions = RunDebugOptions(),
        /** Called when the run is SKIPPED because steps could not be done, not held back. */
        onStepsNotDone: (() -> Unit)? = null,
        onActionStart: (suspend (actionId: String) -> Unit)? = null,
    ): ExecutionStatus? = runFlowById(flowId, triggerVariables, triggerId, debug, onActionStart, onStepsNotDone)

    /**
     * Runs every enabled flow whose NFC trigger matches [tagId] — for a tag that arrived while no
     * trigger was subscribed to hear it (see [com.nexflow.nfc.NfcTagDispatcher]). Each match is
     * attributed to its trigger, so it counts towards an ALL combination like a live event.
     */
    suspend fun runForNfcTag(tagId: String) = coroutineScope {
        repository.observeEnabled().first()
            .flatMap { flow ->
                flow.triggers
                    .filter { it.type == TriggerType.NFC_TAG && NfcTagTriggerHandler.matches(it, tagId) }
                    .map { flow.id to it }
            }
            .forEach { (flowId, trigger) ->
                launch {
                    runFlowById(
                        flowId = flowId,
                        triggerVariables = triggerVariables(
                            TriggerType.NFC_TAG,
                            NfcTagTriggerHandler.eventFor(trigger, tagId),
                        ),
                        triggerId = trigger.id,
                    )
                }
            }
    }

    private suspend fun runFlowById(
        flowId: String,
        triggerVariables: Map<String, String> = emptyMap(),
        triggerId: String? = null,
        debug: RunDebugOptions = RunDebugOptions(),
        onActionStart: (suspend (actionId: String) -> Unit)? = null,
        onStepsNotDone: (() -> Unit)? = null,
    ): ExecutionStatus? {
        val flow = repository.getById(flowId) ?: return null

        // TriggerLogic.ALL: hold this fire until the flow's other triggers have fired too.
        // A single-trigger flow is trivially "all", and is short-circuited so it never touches
        // the gate's state.
        val values = if (
            triggerId != null &&
            flow.triggerLogic == TriggerLogic.ALL &&
            flow.triggers.size > 1
        ) {
            allTriggersGate.onFire(
                flowId = flow.id,
                requiredTriggerIds = flow.triggers.map { it.id },
                firedTriggerId = triggerId,
                variables = triggerVariables,
            ) ?: run {
                Log.d(TAG, "Flow '${flow.name}' waiting: ALL needs its other triggers to fire too")
                return null
            }
        } else {
            triggerVariables
        }

        return runFlow(flow, values, onActionStart, debug, onStepsNotDone)
    }

    private suspend fun runFlow(
        flow: AutomationFlow,
        triggerVariables: Map<String, String>,
        onActionStart: (suspend (actionId: String) -> Unit)? = null,
        debug: RunDebugOptions = RunDebugOptions(),
        onStepsNotDone: (() -> Unit)? = null,
    ): ExecutionStatus? {
        // Skip if this flow is already executing — rapid repeated triggers must not stack
        // overlapping runs of the same flow.
        val run = RunContext(flow, events = executionJournal, debug = debug)
        if (!beginRun(run, currentCoroutineContext().job)) return null
        var failureToast: String? = null
        try {
            val mask = flowSecrets?.maskFor(flow) ?: SecretMask.NONE
            val steps = StepCollector(mask = mask)
            val startMs = System.currentTimeMillis()
            val outcome = (try {
                if (run.control != null) {
                    executionJournal?.begin(run, startMs, triggerVariables[TriggerVariables.TYPE] ?: TriggerType.MANUAL.name, mask)
                }
                scheduledExecution(run, triggerVariables, onActionStart, steps, mask)
            } catch (e: CancellationException) {
                val unknown = interruptedDispatch(run, steps)
                val stopped = (unknown ?: RunOutcome(ExecutionStatus.SKIPPED,
                    context.getString(R.string.run_stopped_midway), phaseOverride = RunPhase.CANCELLED))
                    .let { it.copy(error = it.error?.let(mask::log)) }
                run.control?.finish(stopped.phase(), stopped.error)
                saveOutcome(run, startMs, steps, stopped)
                throw e
            } catch (e: Exception) {
                interruptedDispatch(run, steps)
                    ?: RunOutcome(ExecutionStatus.FAIL, LogText.of("unexpected", e.message))
            }).let { it.copy(error = it.error?.let(mask::log)) }
            run.control?.finish(outcome.phase(), outcome.error)
            saveOutcome(run, startMs, steps, outcome)
            if (outcome.status == ExecutionStatus.FAIL) failureToast = outcome.error
            if (outcome.status == ExecutionStatus.SKIPPED && run.notDone != null) onStepsNotDone?.invoke()
            return outcome.status
        } finally {
            flowImages?.release(run.id, triggerVariables[TriggerVariables.IMAGE])
            endRun(run)
            failureToast?.let { showFailureToast(flow, it) }
        }
    }

    /**
     * Otherwise a run that stopped at its first step looks exactly like a button that does nothing.
     * Held back while any other run is active or queued: a toast over its screen would corrupt the
     * OCR, image and region reads a v2 run makes.
     */
    private suspend fun showFailureToast(flow: AutomationFlow, error: String) {
        if (!ExecutionFeedbackPrefs.isToastEnabled(context) || _runningFlows.value.isNotEmpty()) return
        val reason = LogMessages.render(context, error).orEmpty()
        withContext(Dispatchers.Main + NonCancellable) {
            Toast.makeText(
                context,
                context.getString(R.string.toast_flow_failed, flow.name, reason),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    private suspend fun scheduledExecution(
        run: RunContext,
        triggerVariables: Map<String, String>,
        onActionStart: (suspend (actionId: String) -> Unit)?,
        steps: StepCollector,
        mask: SecretMask,
    ): RunOutcome {
        val flow = run.flow
        if (run.control == null) return executeFlow(run, triggerVariables, onActionStart, steps, mask)
        val execution = flow.metadata?.execution ?: return scheduleFailure("EXECUTION_REQUIRED")
        val needsScreen = flow.copy(actions = flow.actions.filter { it.enabled }).hasGuardedUiSteps
        return when (val scheduled = scheduler.run(execution, needsScreen, run.control) {
            executeFlow(run, triggerVariables, onActionStart, steps, mask)
        }) {
            is ScheduledRun.Finished -> scheduled.result
            ScheduledRun.UiBusy -> scheduleFailure("UI_BUSY")
            ScheduledRun.UiQueueFull -> scheduleFailure("UI_QUEUE_FULL")
            ScheduledRun.UiQueueTimedOut -> scheduleFailure("UI_QUEUE_TIMEOUT")
            ScheduledRun.RunTimedOut -> interruptedDispatch(run, steps) ?: scheduleFailure("RUN_TIMEOUT")
            ScheduledRun.PauseTimedOut -> scheduleFailure("PAUSE_EXPIRED")
        }
    }

    private suspend fun executeFlow(
        run: RunContext,
        suppliedTriggerValues: Map<String, String>,
        onActionStart: (suspend (actionId: String) -> Unit)?,
        steps: StepCollector,
        mask: SecretMask,
    ): RunOutcome {
        val flow = run.flow
        val needsTypedOutputs = flow.actions.any {
            it.enabled && (it.type == ActionType.TEXT_TRANSFORM || it.type == ActionType.UI_QUERY)
        }
        val typedGlobals = if (needsTypedOutputs) globalVariableRepository.observeAll().first() else null
        val globals = typedGlobals?.associate { it.name to it.currentValue } ?: globalVariableRepository.currentValues()
        // A flow that takes shared content still reads its variables when run some other way
        // (shortcut, widget): they are empty then, not left as literal placeholders.
        val shareDefaults = if (flow.triggers.any { it.type == TriggerType.SHARE }) {
            TriggerVariables.keysFor(TriggerType.SHARE).associateWith { "" }
        } else {
            emptyMap()
        }
        val triggerValues = shareDefaults + defaultTriggerVariables() + suppliedTriggerValues
        // Evaluate after queue admission, against the values the actions will see.
        val gate = conditionGate.evaluate(flow.conditions, conditionVariables(flow, globals, triggerValues))
        if (gate is ConditionResult.Unsatisfied) {
            Log.d(TAG, "Flow '${flow.name}' skipped: ${LogText.debug(gate.reason)}")
            return RunOutcome(ExecutionStatus.SKIPPED, gate.reason)
        }

        // The foreground notification reports progress without covering pixels used by a v2 read.
        val usesVisualEvidence = "ui.screenshot" in flow.metadata?.requirements?.capabilities.orEmpty()
        if (!usesVisualEvidence && ExecutionFeedbackPrefs.isToastEnabled(context)) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_flow_running, flow.name),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
        var journalSequence = 0
        val result = interpreter.execute(
            flow = flow,
            globalVariables = globals,
            triggerVariables = triggerValues,
            onActionStart = { actionId ->
                synchronized(runningLock) { activeRuns[run.id]?.actionId }?.value = actionId
                if (run.control != null) executionJournal?.startStep(run.id, actionId)
                onActionStart?.invoke(actionId)
            },
            onGlobalVariableSet = globalVariableRepository::updateValue,
            onStep = { report ->
                steps.add(report)
                if (run.control != null) executionJournal?.step(run.id, journalSequence++, report.masked(mask))
            },
            recordResolvedConfig = DetailedLogPrefs.isEnabled(context),
            run = run,
            globalVariableTypes = typedGlobals.orEmpty().associate { it.name to it.type },
        )
        return when (result) {
            is InterpreterResult.Success -> run.notDone
                ?.let { RunOutcome(ExecutionStatus.SKIPPED, it) }
                ?: RunOutcome(ExecutionStatus.SUCCESS)
            is InterpreterResult.Cancelled -> RunOutcome(ExecutionStatus.SKIPPED, phaseOverride = RunPhase.CANCELLED)
            is InterpreterResult.Failure -> RunOutcome(ExecutionStatus.FAIL, result.message)
        }
    }

    private fun interruptedDispatch(run: RunContext, steps: StepCollector): RunOutcome? {
        val pending = run.pendingUiDispatch ?: return null
        val message = pending.uncertaintyMessage()
        steps.add(StepReport(
            actionId = pending.action.id,
            actionType = pending.action.type,
            depth = pending.depth,
            iteration = pending.iteration,
            status = ExecutionStatus.FAIL,
            errorMessage = message,
        ))
        return RunOutcome(ExecutionStatus.FAIL, message)
    }

    private fun scheduleFailure(reason: String) =
        RunOutcome(ExecutionStatus.FAIL, LogText.of("flow_schedule_failed", reason))

    private suspend fun saveOutcome(run: RunContext, startMs: Long, steps: StepCollector, outcome: RunOutcome) {
        // Cancellation must not erase a recorded dispatch or its observed result.
        withContext(NonCancellable) {
            if (run.control != null) executionJournal?.finish(run.id, outcome.phase(), outcome.error)
            repository.saveExecutionLog(
                ExecutionLog(
                    id = run.id,
                    flowId = run.flow.id,
                    triggeredAt = startMs,
                    status = outcome.status,
                    errorMessage = outcome.error,
                    executionDurationMs = System.currentTimeMillis() - startMs,
                ),
                steps = steps.toSteps(run.id),
            )
        }
    }

    private data class RunOutcome(
        val status: ExecutionStatus,
        val error: String? = null,
        val phaseOverride: RunPhase? = null,
    ) {
        fun phase(): RunPhase = phaseOverride ?: when {
            isUncertainUiResult(error) -> RunPhase.OUTCOME_UNKNOWN
            status == ExecutionStatus.FAIL -> RunPhase.FAILED
            else -> RunPhase.SUCCEEDED
        }
    }

    private data class ActiveRun(
        val run: RunContext,
        val job: Job,
        val actionId: MutableStateFlow<String?> = MutableStateFlow(null),
    )

    /**
     * Claim the run slot for the flow. Compare-and-set under a lock rather than a plain
     * [MutableStateFlow.update]: the caller needs to know whether *it* was the one that
     * claimed the slot, and two triggers firing in the same instant must not both decide
     * they did.
     *
     * @return false when the flow is already running, in which case this run is dropped.
     */
    private fun beginRun(run: RunContext, job: Job): Boolean = synchronized(runningLock) {
        val flow = run.flow
        if (_runningFlows.value.any { it.id == flow.id }) return false
        val active = ActiveRun(run, job)
        activeRuns[run.id] = active
        _runningFlows.value = _runningFlows.value +
            RunningFlow(flow.id, flow.name, System.currentTimeMillis(), run.id, run.control?.state, active.actionId.asStateFlow())
        true
    }

    private fun endRun(run: RunContext) = synchronized(runningLock) {
        activeRuns.remove(run.id)
        _runningFlows.value = _runningFlows.value.filterNot { it.runId == run.id }
    }

    /**
     * What the conditions are evaluated against: the same names the actions will see, so
     * `{{trigger.body}}` or `{{g:mode}}` mean the same thing in a constraint and in an action.
     * Flow variables contribute their declared defaults — nothing has run yet to change them.
     */
    private fun conditionVariables(
        flow: AutomationFlow,
        globals: Map<String, String>,
        triggerValues: Map<String, String>,
    ): Map<String, String> = buildMap {
        flow.variables.forEach { put(it.name, it.defaultValue) }
        globals.forEach { (name, value) -> put("${FlowInterpreter.GLOBAL_PREFIX}$name", value) }
        triggerValues.forEach { (name, value) -> put("${FlowInterpreter.TRIGGER_PREFIX}$name", value) }
    }

    /** Values every run carries even when the caller supplied none (manual runs, widget, tile). */
    private fun defaultTriggerVariables(): Map<String, String> = mapOf(
        TriggerVariables.TYPE to TriggerType.MANUAL.name,
        TriggerVariables.TIMESTAMP to System.currentTimeMillis().toString(),
    )

    /**
     * Trigger-reported values plus the two the engine always supplies. Engine values are applied
     * last so a handler cannot accidentally overwrite the type or the timestamp.
     */
    private fun triggerVariables(type: TriggerType, event: TriggerEvent): Map<String, String> =
        event.metadata + mapOf(
            TriggerVariables.TYPE to type.name,
            TriggerVariables.TIMESTAMP to event.timestampMs.toString(),
        )

    /**
     * One subscription: a trigger of a flow, as configured. A trigger whose config changes is a
     * different key, so editing it re-subscribes that trigger alone.
     */
    private data class TriggerKey(val flowId: String, val trigger: Trigger)
}

/**
 * One flow the engine is executing right now. Carries the name so that surfaces without
 * access to the repository — the foreground-service notification in particular — can say
 * *which* flow is running rather than just that something is.
 */
data class RunningFlow(
    val id: String,
    val name: String,
    val startedAt: Long,
    val runId: String,
    val control: StateFlow<RunControlState>?,
    val currentActionId: StateFlow<String?>,
)
