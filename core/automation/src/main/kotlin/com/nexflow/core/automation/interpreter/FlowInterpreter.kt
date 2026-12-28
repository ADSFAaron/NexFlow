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
package com.nexflow.core.automation.interpreter

import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.execution.RunPosition
import com.nexflow.core.automation.execution.RunOutputs
import com.nexflow.core.automation.executor.TextTransformExecutor
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionPreflight
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Variable
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.nexflow.core.automation.LogText
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.UiPredicates

/**
 * One action's outcome as the interpreter sees it, before a run has an id to file it under.
 *
 * The caller turns these into [com.nexflow.core.automation.model.ExecutionStep]s by adding the
 * run's id and a sequence number — the interpreter deliberately knows nothing about how (or
 * whether) they are stored.
 */
data class StepReport(
    val actionId: String,
    val actionType: ActionType,
    val depth: Int,
    val iteration: Int,
    val status: ExecutionStatus,
    val errorMessage: String? = null,
    val note: String? = null,
    val resolvedConfig: String? = null,
    val durationMs: Long = 0L,
)

/**
 * Interprets and executes a Flow's action list, including control-flow constructs
 * (IF/ELSE/END_IF, REPEAT/END_REPEAT) and variable substitution.
 *
 * This class is pure Kotlin with no Android dependencies so it can be unit-tested on the JVM.
 */
class FlowInterpreter(
    executors: Map<ActionType, ActionExecutor>,
    private val rateLimiter: ActionRateLimiter = ActionRateLimiter.UNLIMITED,
) {
    private val executors = executors + (ActionType.TEXT_TRANSFORM to TextTransformExecutor)
    /**
     * @param globalVariables cross-flow variables (name -> current value). They are merged into
     *   the run's variable map under the [GLOBAL_PREFIX] namespace, so a flow references them as
     *   `{{g:name}}` and they never collide with a flow's own variables.
     * @param triggerVariables what the trigger reported about the event that started this run
     *   (see [com.nexflow.core.automation.trigger.TriggerVariables]), merged under the
     *   [TRIGGER_PREFIX] namespace — a flow reads the incoming SMS body as `{{trigger.body}}`.
     *   Empty for a manual run that carries no event.
     * @param onGlobalVariableSet invoked (with the un-prefixed name) whenever a SET_VARIABLE action
     *   writes a `g:`-namespaced variable, so the caller can persist the new value for other flows.
     *   Only names present in [globalVariables] can be written — a write to an unknown `g:` name
     *   fails the run instead of silently creating a variable nobody declared (see
     *   [InterpreterResult.Failure]), so a typo surfaces in the execution log.
     * @param onStep invoked once per executed action with its outcome, in execution order. This is
     *   what the per-run build log is built from, so it fires for successes too — and for actions
     *   skipped because they are disabled, which is otherwise indistinguishable from "never
     *   reached". Control-flow end markers (END_IF, END_REPEAT, END_MENU, ELSE, MENU_CASE) are not
     *   reported: they do no work, and a log of them is noise the user has to read past.
     * @param recordResolvedConfig include each action's post-substitution config in its report.
     *   Off by default — that config is the actual URL, message body and header values the run
     *   used, which is exactly why it is useful for debugging and exactly why it should not be
     *   written to storage unless the user asked for it.
     */
    suspend fun execute(
        flow: Flow,
        globalVariables: Map<String, String> = emptyMap(),
        triggerVariables: Map<String, String> = emptyMap(),
        onActionStart: (suspend (actionId: String) -> Unit)? = null,
        onGlobalVariableSet: (suspend (name: String, value: String) -> Unit)? = null,
        onStep: (suspend (StepReport) -> Unit)? = null,
        recordResolvedConfig: Boolean = false,
        run: RunContext = RunContext(flow),
        globalVariableTypes: Map<String, VariableType> = emptyMap(),
    ): InterpreterResult = withContext(run) {
        require(run.flow == flow) { "Run context belongs to a different flow" }
        // No whole-flow preflight: file contents are checked once, at import (FlowExecutionValidator).
        // At run time each step only guards itself, so the steps before a broken one still run.

        run.outputs = RunOutputs(
            flow.variables.associate { it.name to it.type } +
                globalVariableTypes.filterKeys { it in globalVariables }.mapKeys { (name, _) -> "$GLOBAL_PREFIX$name" },
            onGlobalVariableSet,
        )
        val variables = buildVariableMap(flow.variables)
        globalVariables.forEach { (name, value) -> variables["$GLOBAL_PREFIX$name"] = value }
        triggerVariables.forEach { (name, value) -> variables["$TRIGGER_PREFIX$name"] = value }
        val actions = flow.actions.sortedBy { it.order }
        executeBlock(
            actions = actions,
            variables = variables,
            startIndex = 0,
            endIndex = actions.size,
            knownGlobals = globalVariables.keys,
            onActionStart = onActionStart,
            onGlobalVariableSet = onGlobalVariableSet,
            sink = onStep?.let { StepSink(recordResolvedConfig, it) },
            run = run,
        )
    }

    /** Checks the executor's supported inputs without executing the action. Used when editing, not when running. */
    fun actionRejection(flow: Flow, action: Action): String? {
        val executor = executors[action.type]
        return when {
            executor is ActionPreflight -> executor.rejection(flow, action)
            executor == null && V2Actions.contains(action.type.name) -> LogText.of("no_executor", action.type)
            action.policy != null -> LogText.of("action_policy_unsupported", action.type)
            else -> null
        }
    }

    /**
     * Per-run step reporting. Bundled into one object so the run-scoped setting travels with the
     * callback down the recursion instead of becoming another parameter at every call site — and
     * so `null` means "nobody is listening", letting the hot path skip the work entirely.
     */
    private class StepSink(
        val recordResolvedConfig: Boolean,
        val emit: suspend (StepReport) -> Unit,
    )

    /**
     * Records the step as failed and returns the run-level failure carrying the same message.
     * Every abort path goes through here so no failure can reach the run summary without also
     * marking the row that caused it — "the run failed" with no row highlighted is the exact
     * hole this whole mechanism exists to close.
     */
    private suspend fun reportFailure(
        sink: StepSink?,
        action: Action,
        depth: Int,
        iteration: Int,
        startedAt: TimeSource.Monotonic.ValueTimeMark,
        message: String,
        cause: Throwable? = null,
        resolvedConfig: String? = null,
    ): InterpreterResult {
        sink?.emit(
            StepReport(
                actionId = action.id,
                actionType = action.type,
                depth = depth,
                iteration = iteration,
                status = ExecutionStatus.FAIL,
                errorMessage = message,
                resolvedConfig = resolvedConfig,
                durationMs = startedAt.elapsedNow().inWholeMilliseconds,
            ),
        )
        return InterpreterResult.Failure(message, cause)
    }

    /** Renders an interpolated config for the log; `null` unless the user opted into detail. */
    private fun StepSink.configOf(action: Action): String? =
        if (recordResolvedConfig) {
            // A wait or check has no config of its own: what it waits for is in its conditions.
            val waitsFor = action.policy?.preconditions
                ?.takeIf { it.isNotEmpty() && (action.type == ActionType.UI_WAIT || action.type == ActionType.UI_ASSERT) }
                ?.let { "$PRECONDITIONS_KEY: ${UiPredicates.encode(it)}" }
            (action.config.entries
                .filter { it.value.isNotBlank() }
                .map { (k, v) -> "$k: $v" } + listOfNotNull(waitsFor))
                .joinToString("\n")
                .takeIf { it.isNotEmpty() }
        } else {
            null
        }

    private suspend fun executeBlock(
        actions: List<Action>,
        variables: MutableMap<String, String>,
        startIndex: Int,
        endIndex: Int,
        knownGlobals: Set<String>,
        onActionStart: (suspend (actionId: String) -> Unit)? = null,
        onGlobalVariableSet: (suspend (name: String, value: String) -> Unit)? = null,
        sink: StepSink? = null,
        depth: Int = 0,
        iteration: Int = 0,
        run: RunContext,
    ): InterpreterResult {
        var i = startIndex
        while (i < endIndex) {
            currentCoroutineContext().ensureActive()
            val action = actions[i]
            if (!action.enabled) {
                // Reported, not silently passed over: "this action is switched off" and "the run
                // never got this far" look identical in a log that omits it, and they call for
                // opposite fixes.
                sink?.emit(
                    StepReport(
                        actionId = action.id,
                        actionType = action.type,
                        depth = depth,
                        iteration = iteration,
                        status = ExecutionStatus.SKIPPED,
                        note = NOTE_DISABLED,
                    ),
                )
                i++
                continue
            }
            run.control?.checkpoint(RunPosition(action.id, iteration))
            onActionStart?.invoke(action.id)
            val startedAt = TimeSource.Monotonic.markNow()
            val unavailable = action.configJson.asSequence()
                .flatMap { (key, value) -> interpolationFields(action.type, key, value) }
                .flatMap { ExpressionEvaluator.references(it.content).asSequence() }
                .firstOrNull(run.outputs::isUnavailable)
            if (unavailable != null) {
                return reportFailure(sink, action, depth, iteration, startedAt, LogText.of("output_unavailable", unavailable))
            }

            when (action.type) {
                ActionType.IF_BLOCK -> {
                    val expression = action.config["expression"] ?: ""
                    val conditionMet = evaluateExpression(expression, variables)
                    val elseIndex = findMatchingElse(actions, i)
                    val endIfIndex = findMatchingEndIf(actions, i)

                    // Emitted before the branch runs, so the log reads in execution order: the
                    // condition row, then whatever it let through. Which way it went is the whole
                    // reason a user opens the log of a flow that "did nothing".
                    sink?.emit(
                        StepReport(
                            actionId = action.id,
                            actionType = action.type,
                            depth = depth,
                            iteration = iteration,
                            status = ExecutionStatus.SUCCESS,
                            note = if (conditionMet) NOTE_IF_TRUE else NOTE_IF_FALSE,
                            resolvedConfig = sink.configOf(interpolateAction(action, variables)),
                            durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                        ),
                    )

                    if (conditionMet) {
                        val blockEnd = if (elseIndex != -1) elseIndex else endIfIndex
                        val result = executeBlock(actions, variables, i + 1, blockEnd, knownGlobals, onActionStart, onGlobalVariableSet, sink, depth + 1, iteration, run = run)
                        if (result !is InterpreterResult.Success) return result
                    } else if (elseIndex != -1) {
                        val result = executeBlock(actions, variables, elseIndex + 1, endIfIndex, knownGlobals, onActionStart, onGlobalVariableSet, sink, depth + 1, iteration, run = run)
                        if (result !is InterpreterResult.Success) return result
                    }
                    i = endIfIndex + 1
                }

                ActionType.REPEAT_BLOCK -> {
                    // Clamp to a sane bound: a malformed/imported flow with a huge count would
                    // otherwise block the single execution dispatcher indefinitely.
                    val count = (action.config["count"]?.toIntOrNull() ?: 1)
                        .coerceIn(0, MAX_REPEAT_COUNT)
                    val endRepeatIndex = findMatchingEndRepeat(actions, i)
                    sink?.emit(
                        StepReport(
                            actionId = action.id,
                            actionType = action.type,
                            depth = depth,
                            iteration = iteration,
                            status = ExecutionStatus.SUCCESS,
                            note = "$NOTE_REPEAT$count",
                            durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                        ),
                    )
                    repeat(count) { round ->
                        // Cooperatively yield so a long loop stays cancellable (e.g. when the
                        // user stops the flow or the service is torn down).
                        yield()
                        // The round number rides down with the block: it is what lets the log
                        // group a loop's steps by pass instead of listing count × body rows flat.
                        val result = executeBlock(actions, variables, i + 1, endRepeatIndex, knownGlobals, onActionStart, onGlobalVariableSet, sink, depth + 1, round, run = run)
                        if (result !is InterpreterResult.Success) return result
                    }
                    i = endRepeatIndex + 1
                }

                ActionType.SET_VARIABLE -> {
                    // Fails the step before it fails the run, so the build log points at this row
                    // rather than only carrying the message up to the run's summary.
                    suspend fun fail(message: String, cause: Throwable? = null): InterpreterResult {
                        sink?.emit(
                            StepReport(
                                actionId = action.id,
                                actionType = action.type,
                                depth = depth,
                                iteration = iteration,
                                status = ExecutionStatus.FAIL,
                                errorMessage = message,
                                durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                            ),
                        )
                        return InterpreterResult.Failure(message, cause)
                    }

                    // UI writes "variable_name"; older flows and MacroDroid imports may use "name"
                    val name = action.config["variable_name"] ?: action.config["name"]
                        ?: return fail(LogText.of("set_var_no_name"))
                    val template = action.config["value"] ?: ""
                    val interpolated = interpolate(template, variables)
                    // "{{counter}} + 1" has to come out as a number, not as the text "5 + 1" that
                    // grows by three characters every run. Anything that is not arithmetic — which
                    // is most values — is stored exactly as interpolated. Judged on the template,
                    // not on the interpolated text: a value from outside must never be evaluated.
                    val newValue = try {
                        ExpressionEvaluator.arithmeticOrNull(template, variables) ?: interpolated
                    } catch (e: ArithmeticException) {
                        return fail(LogText.of("set_var_eval", name, interpolated, e.message), e)
                    }
                    // `x = {{x}}{{x}}` inside a REPEAT doubles every round and is out of memory
                    // within forty. Fail the step long before that, while the message still fits.
                    if (newValue.length > MAX_VARIABLE_LENGTH) {
                        return fail(LogText.of("set_var_too_long", name, newValue.length, MAX_VARIABLE_LENGTH))
                    }
                    if (name.startsWith(GLOBAL_PREFIX)) {
                        // A g:-write must target a global the user actually declared. Failing here
                        // (rather than writing a run-local copy nobody persists) keeps the typo case
                        // consistent: the name is never readable, and the run's log names it.
                        val bare = name.removePrefix(GLOBAL_PREFIX)
                        if (bare !in knownGlobals) {
                            return fail(unknownGlobalMessage(bare))
                        }
                        variables[name] = newValue
                        onGlobalVariableSet?.invoke(bare, newValue)
                    } else {
                        variables[name] = newValue
                    }
                    sink?.emit(
                        StepReport(
                            actionId = action.id,
                            actionType = action.type,
                            depth = depth,
                            iteration = iteration,
                            status = ExecutionStatus.SUCCESS,
                            // The assignment is this action's entire observable effect, so detail
                            // mode shows the value itself rather than the "{{x}} + 1" that made it.
                            resolvedConfig = if (sink.recordResolvedConfig) "$name = $newValue" else null,
                            durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                        ),
                    )
                    i++
                }

                ActionType.SHOW_MENU -> {
                    val interpolatedAction = interpolateAction(action, variables)
                    val executor = executors[ActionType.SHOW_MENU]
                        ?: return reportFailure(sink, action, depth, iteration, startedAt, LogText.of("no_executor", ActionType.SHOW_MENU))
                    val result = try {
                        executor.execute(interpolatedAction, variables)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        ActionResult.Failure(LogText.of("action_threw", ActionType.SHOW_MENU, e.message), e)
                    }
                    if (result is ActionResult.Failure) {
                        return reportFailure(sink, action, depth, iteration, startedAt, result.message, result.cause)
                    }
                    if (result is ActionResult.Skipped) {
                        // Dismissed without choosing. Recorded so the log still shows the menu
                        // appeared and how long it waited — "nothing happened" and "the user
                        // changed their mind" are the two readings this has to separate.
                        sink?.emit(
                            StepReport(
                                actionId = action.id,
                                actionType = action.type,
                                depth = depth,
                                iteration = iteration,
                                status = ExecutionStatus.SKIPPED,
                                note = result.note ?: NOTE_MENU_CANCELLED,
                                durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                            ),
                        )
                        return InterpreterResult.Cancelled
                    }
                    val choice = variables["__menu_choice__"] ?: ""
                    val endMenuIndex = findMatchingEndMenu(actions, i)
                    val caseIndex = findMenuCase(actions, i, endMenuIndex, choice)
                    // What the user picked is the branch point, and unlike an IF it is not
                    // recoverable from the flow — nothing else in the run records the choice.
                    sink?.emit(
                        StepReport(
                            actionId = action.id,
                            actionType = action.type,
                            depth = depth,
                            iteration = iteration,
                            status = ExecutionStatus.SUCCESS,
                            note = "$NOTE_MENU$choice",
                            durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                        ),
                    )
                    if (caseIndex != -1) {
                        val nextBoundary = findNextMenuCaseOrEnd(actions, caseIndex + 1, endMenuIndex)
                        val blockResult = executeBlock(actions, variables, caseIndex + 1, nextBoundary, knownGlobals, onActionStart, onGlobalVariableSet, sink, depth + 1, iteration, run = run)
                        if (blockResult !is InterpreterResult.Success) return blockResult
                    }
                    i = endMenuIndex + 1
                }

                ActionType.ELSE_BLOCK, ActionType.END_IF, ActionType.END_REPEAT,
                ActionType.MENU_CASE, ActionType.END_MENU -> i++

                else -> {
                    // An uncalibrated target must never be dispatched; the steps before it already ran.
                    if (action.origin?.bindingStatus == BindingStatus.NEEDS_BINDING) {
                        return reportFailure(sink, action, depth, iteration, startedAt, LogText.of("target_needs_binding", action.id))
                    }
                    policyViolation(action)?.let { message ->
                        return reportFailure(sink, action, depth, iteration, startedAt, message)
                    }
                    val category = RateLimitCategory.of(action)
                    if (category != null && !rateLimiter.tryAcquire(run.flow, action, category)) {
                        // Skipped, not failed: the rest of the flow (a notification, a log line)
                        // is still worth running, and a limit is not an error in the flow.
                        sink?.emit(
                            StepReport(
                                actionId = action.id,
                                actionType = action.type,
                                depth = depth,
                                iteration = iteration,
                                status = ExecutionStatus.SKIPPED,
                                note = "$NOTE_RATE_LIMITED${category.perMinute}",
                            ),
                        )
                        i++
                        continue
                    }
                    val interpolatedAction = interpolateAction(action, variables)
                    val executor = executors[action.type]
                        ?: return reportFailure(sink, action, depth, iteration, startedAt, LogText.of("no_executor", action.type))
                    run.currentDepth = depth
                    run.currentIteration = iteration
                    val result = try {
                        executor.execute(interpolatedAction, variables)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        val message = run.pendingUiDispatch?.uncertaintyMessage()
                            ?: LogText.of("action_threw", action.type, e.message)
                        ActionResult.Failure(message, e)
                    }
                    if (result is ActionResult.Failure) {
                        val failure = reportFailure(
                            sink, action, depth, iteration, startedAt, result.message, result.cause,
                            resolvedConfig = sink?.configOf(interpolatedAction),
                        )
                        run.finishStep()
                        return failure
                    }
                    sink?.emit(
                        StepReport(
                            actionId = action.id,
                            actionType = action.type,
                            depth = depth,
                            iteration = iteration,
                            status = if (result is ActionResult.Skipped) ExecutionStatus.SKIPPED else ExecutionStatus.SUCCESS,
                            note = when (result) {
                                is ActionResult.Completed -> result.note
                                is ActionResult.Skipped -> result.note
                                else -> null
                            },
                            resolvedConfig = sink.configOf(interpolatedAction),
                            durationMs = startedAt.elapsedNow().inWholeMilliseconds,
                        ),
                    )
                    run.finishStep()
                    // An unanswered question ends the run, like a dismissed menu: the steps after
                    // it were written expecting the answer.
                    if (action.type == ActionType.ASK_INPUT && result is ActionResult.Skipped) {
                        return InterpreterResult.Cancelled
                    }
                    i++
                }
            }
        }
        return InterpreterResult.Success
    }

    // Replaces {{varName}} tokens with current variable values.
    internal fun interpolate(template: String, variables: Map<String, String>): String =
        ExpressionEvaluator.interpolate(template, variables)

    private fun interpolateAction(action: Action, variables: Map<String, String>): Action {
        fun resolveText(value: JsonElement): JsonElement =
            if (value is JsonPrimitive && value.isString) JsonPrimitive(interpolate(value.content, variables))
            else value

        val resolved = action.configJson.mapValues { (key, value) ->
            when {
                action.type == ActionType.SHOW_MENU && key == "options" && value is JsonArray ->
                    JsonArray(value.map(::resolveText))
                canInterpolate(action.type, key) -> resolveText(value)
                else -> value
            }
        }
        return action.copy(configJson = JsonObject(resolved))
    }

    private fun interpolationFields(type: ActionType, key: String, value: JsonElement): Sequence<JsonPrimitive> {
        val values = when {
            type == ActionType.SHOW_MENU && key == "options" && value is JsonArray -> value.asSequence()
            canInterpolate(type, key) -> sequenceOf(value)
            else -> emptySequence()
        }
        return values.filterIsInstance<JsonPrimitive>().filter { it.isString }
    }

    private fun canInterpolate(type: ActionType, key: String): Boolean =
        when (type) {
            ActionType.TEXT_TRANSFORM -> key == "input"
            ActionType.UI_SET_TEXT -> key == "text"
            ActionType.UI_WAIT_FOR_USER -> key == "message"
            ActionType.UI_TAP, ActionType.UI_GESTURE -> key in ScreenGestures.keys(type.name)
            else -> !V2Actions.contains(type.name)
        }

    /** @see ExpressionEvaluator.evaluate */
    internal fun evaluateExpression(expression: String, variables: Map<String, String>): Boolean =
        ExpressionEvaluator.evaluate(expression, variables)

    private fun findMatchingEndIf(actions: List<Action>, ifIndex: Int): Int {
        var depth = 0
        for (i in ifIndex until actions.size) {
            when (actions[i].type) {
                ActionType.IF_BLOCK -> depth++
                ActionType.END_IF -> { depth--; if (depth == 0) return i }
                else -> {}
            }
        }
        return actions.size - 1
    }

    private fun findMatchingElse(actions: List<Action>, ifIndex: Int): Int {
        var depth = 0
        for (i in ifIndex until actions.size) {
            when (actions[i].type) {
                ActionType.IF_BLOCK -> depth++
                ActionType.END_IF -> { depth--; if (depth == 0) return -1 }
                ActionType.ELSE_BLOCK -> { if (depth == 1) return i }
                else -> {}
            }
        }
        return -1
    }

    private fun findMatchingEndRepeat(actions: List<Action>, repeatIndex: Int): Int {
        var depth = 0
        for (i in repeatIndex until actions.size) {
            when (actions[i].type) {
                ActionType.REPEAT_BLOCK -> depth++
                ActionType.END_REPEAT -> { depth--; if (depth == 0) return i }
                else -> {}
            }
        }
        return actions.size - 1
    }

    private fun findMatchingEndMenu(actions: List<Action>, menuIndex: Int): Int {
        var depth = 0
        for (i in menuIndex until actions.size) {
            when (actions[i].type) {
                ActionType.SHOW_MENU -> depth++
                ActionType.END_MENU -> { depth--; if (depth == 0) return i }
                else -> {}
            }
        }
        return actions.size - 1
    }

    private fun findMenuCase(actions: List<Action>, menuIndex: Int, endMenuIndex: Int, choice: String): Int {
        var depth = 0
        for (i in menuIndex until endMenuIndex) {
            when (actions[i].type) {
                ActionType.SHOW_MENU -> depth++
                ActionType.END_MENU -> depth--
                ActionType.MENU_CASE -> if (depth == 1 && actions[i].config["option"] == choice) return i
                else -> {}
            }
        }
        return -1
    }

    private fun findNextMenuCaseOrEnd(actions: List<Action>, startIndex: Int, endMenuIndex: Int): Int {
        var depth = 0
        for (i in startIndex until endMenuIndex) {
            when (actions[i].type) {
                ActionType.SHOW_MENU -> depth++
                ActionType.END_MENU -> depth--
                ActionType.MENU_CASE -> if (depth == 0) return i
                else -> {}
            }
        }
        return endMenuIndex
    }

    /** The [ActionPolicy] rule [action] breaks as configured, checked before interpolation. */
    private fun policyViolation(action: Action): String? {
        ActionPolicy.LITERAL_ONLY_KEYS[action.type]?.forEach { key ->
            val raw = action.config[key].orEmpty()
            if (ExpressionEvaluator.references(raw).isNotEmpty()) return ActionPolicy.literalOnlyMessage(key)
        }
        return null
    }

    private fun buildVariableMap(variables: List<Variable>): MutableMap<String, String> =
        variables.associate { it.name to it.defaultValue }.toMutableMap()

    companion object {
        /** Upper bound for a single REPEAT block's iteration count. */
        const val MAX_REPEAT_COUNT = 10_000

        /**
         * Longest value a SET_VARIABLE may store. Four times the largest HTTP response a variable
         * can receive (256 KB), so no real flow comes near it; a value that doubles each REPEAT
         * round hits it in a couple of dozen rounds instead of exhausting memory.
         */
        const val MAX_VARIABLE_LENGTH = 1_048_576

        /** Namespace prefix for global (cross-flow) variables, referenced as `{{g:name}}`. */
        const val GLOBAL_PREFIX = "g:"

        /**
         * Namespace prefix for values supplied by the trigger, referenced as `{{trigger.name}}`.
         * Mirrors [com.nexflow.core.automation.trigger.TriggerVariables.PREFIX], kept here so the
         * interpreter stays independent of the trigger package.
         */
        const val TRIGGER_PREFIX = "trigger."

        /** Failure text for a SET_VARIABLE that targets a `g:` name no global variable declares. */
        fun unknownGlobalMessage(bareName: String): String =
            LogText.of("unknown_global", "$GLOBAL_PREFIX$bareName")

        // Tokens for StepReport.note. The UI turns these into localized text at render time, so a
        // log written in one language still reads correctly after the user switches to another.
        // The two carrying an argument keep the trailing colon in the constant.
        /** The line of a wait's logged config that holds its conditions; the run log reads it back. */
        const val PRECONDITIONS_KEY = "preconditions"

        const val NOTE_DISABLED = "disabled"
        const val NOTE_IF_TRUE = "if_true"
        const val NOTE_IF_FALSE = "if_false"
        const val NOTE_REPEAT = "repeat:"
        const val NOTE_MENU = "menu:"
        const val NOTE_MENU_CANCELLED = "menu_cancelled"

        /** Nobody answered the menu in time; the run stopped there, as for a dismissal. */
        const val NOTE_MENU_TIMED_OUT = "menu_timed_out"
        const val NOTE_INPUT_CANCELLED = "input_cancelled"
        const val NOTE_INPUT_TIMED_OUT = "input_timed_out"

        /** Followed by the per-minute limit that was hit, e.g. `rate_limited:5`. */
        const val NOTE_RATE_LIMITED = "rate_limited:"
    }
}

sealed class InterpreterResult {
    data object Success : InterpreterResult()
    data class Failure(val message: String, val cause: Throwable? = null) : InterpreterResult()

    /**
     * The user closed a menu without choosing. The run stops here — the menu is a branch point,
     * and with no branch taken there is nothing sensible to carry on with — but it is not a
     * failure: nothing went wrong, the user said "never mind".
     */
    data object Cancelled : InterpreterResult()
}
