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
package com.nexflow.core.automation.ui

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.executor.ActionPreflight
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.EvidencePolicy
import com.nexflow.core.flowschema.FailurePolicy
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiSetCheckedConfig
import com.nexflow.core.flowschema.UiSetTextConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Ensures a NODE has the requested state. An uncertain write is never repeated. */
class NodeMutationExecutor(
    override val supportedType: ActionType,
    private val driver: UiNodeDriver,
    private val clock: TimeSource = TimeSource.Monotonic,
) : ActionPreflight {
    init {
        require(supportedType == ActionType.UI_SET_TEXT || supportedType == ActionType.UI_SET_CHECKED)
    }

    override fun rejection(flow: Flow, action: Action): String? = try {
        prepare(flow, action)
        null
    } catch (error: IllegalArgumentException) {
        LogText.of("ui_node_change_failed", error.message ?: "CONFIG")
    }

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val run = currentCoroutineContext()[RunContext] ?: return failure("NO_RUN_CONTEXT")
        val step = try {
            prepare(run.flow, action)
        } catch (error: IllegalArgumentException) {
            return failure(error.message ?: "CONFIG")
        }
        var latest: Truth? = null
        val lastRead = LastRead()
        // A field that is present but not yet editable, or a switch not yet enabled, is looked at
        // again before anything is sent; see [awaitActionable].
        suspend fun attempt() = awaitActionable(run, reveal = {
            driver.revealTarget(step.app, step.target) { it.accepts(step.policy.preconditions, step.app) }
        }) { changeOnce(run, action, step).also(lastRead::record) }
        val result = withTimeoutOrNull(step.policy.timeoutMs ?: 10_000) {
            var result = attempt()
            // Churn before the platform call is safe to re-observe. No replay is allowed once
            // Android received the state-changing request.
            var remaining = 5
            while (result is UiResult.Failed && result.reason == UiFailure.STALE_SNAPSHOT &&
                run.pendingUiDispatch == null && remaining-- > 0
            ) {
                delay(80)
                result = attempt()
            }
            if (result is UiResult.Failed) return@withTimeoutOrNull dispatchFailure(result, action)
            if (!(result as UiResult.Available).value) {
                return@withTimeoutOrNull ActionResult.Skipped(NOTE_STATE_ALREADY_SET, done = true)
            }

            awaitStableTruth(Truth.TRUE, step.policy.stabilityWindowMs(isAssertion = false), clock) {
                verify(step, driver.observe(step.app)).also { latest = it }
            }
            ActionResult.Completed(NOTE_NODE_STATE_VERIFIED)
        }
        return result ?: when {
            run.pendingUiDispatch == null -> driver.timedOut(lastRead)
            latest == Truth.FALSE -> failure("POSTCONDITION_FAILED")
            else -> uncertain(action)
        }
    }

    /** Returns false when the current node already has the requested state. */
    private suspend fun changeOnce(run: RunContext, action: Action, step: Prepared): UiResult<Boolean> {
        val before = observe(step)
        if (before is UiResult.Failed) return before
        var resolved = (before as UiResult.Available).value
        val value = step.matches(resolved.node)
        if (value == Truth.TRUE) return UiResult.Available(false)
        if (step.command == NodeCommand.ToggleChecked && value == Truth.UNKNOWN) {
            return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
        }
        if (step.command is NodeCommand.SetText && !resolved.node.focused) {
            if (!resolved.node.editable) return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
            val focused = send(run, action, step, resolved.screen, NodeCommand.Focus)
            if (focused is UiResult.Failed) return focused
            run.finishStep()
            val fresh = observe(step)
            if (fresh is UiResult.Failed) return fresh
            resolved = (fresh as UiResult.Available).value
            if (!resolved.node.focused) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            if (step.matches(resolved.node) == Truth.TRUE) return UiResult.Available(false)
        }
        return when (val sent = send(run, action, step, resolved.screen, step.command)) {
            is UiResult.Failed -> sent
            is UiResult.Available -> UiResult.Available(true)
        }
    }

    private suspend fun observe(step: Prepared): UiResult<Resolved> = when (val current = driver.observe(step.app)) {
        is UiResult.Failed -> current
        is UiResult.Available -> {
            val snapshot = current.value
            if (!snapshot.accepts(step.policy.preconditions, step.app)) UiResult.Failed(UiFailure.PRECONDITION_FAILED)
            else when (val resolved = NodeSelector.resolve(snapshot, step.target)) {
                is UiResult.Available -> UiResult.Available(Resolved(snapshot, resolved.value.node))
                is UiResult.Failed -> resolved
            }
        }
    }

    private suspend fun send(
        run: RunContext,
        action: Action,
        step: Prepared,
        screen: ScreenSnapshot,
        command: NodeCommand,
    ): UiResult<Unit> {
        run.recordDispatchIntent(action)
        return driver.perform(
            screen, step.target, command,
            acceptsFreshSnapshot = { it.accepts(step.policy.preconditions, step.app) },
            onDispatchStarted = { run.markUiDispatch(action) },
        )
    }

    private fun verify(step: Prepared, current: UiResult<ScreenSnapshot>): Truth {
        if (current !is UiResult.Available) return Truth.UNKNOWN
        val screen = current.value
        val node = NodeSelector.resolve(screen, step.target)
        val state = if (node is UiResult.Available) step.matches(node.value.node) else Truth.UNKNOWN
        val post = step.policy.postconditions
        if (post.isEmpty()) return state
        val declared = screen.evaluate(post, step.app)
        if (step.command is NodeCommand.SetText) return declared
        return when {
            state == Truth.FALSE || declared == Truth.FALSE -> Truth.FALSE
            state == Truth.TRUE && declared == Truth.TRUE -> Truth.TRUE
            else -> Truth.UNKNOWN
        }
    }

    private fun prepare(flow: Flow, action: Action): Prepared {
        val metadata = requireNotNull(flow.metadata) { "FLOW_FORMAT" }
        require(flow.schemaVersion == 2 && action.type == supportedType) { "FLOW_FORMAT" }
        val config = try {
            V2Actions.decode(action.type.name, action.configJson, "/actions/${action.id}/config")
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("CONFIG")
        }
        val (target, command, checked) = when (config) {
            is UiSetTextConfig -> {
                require(config.text.length <= FlowInterpreter.MAX_VARIABLE_LENGTH) { "INPUT_TOO_LARGE" }
                Triple(config.target, NodeCommand.SetText(config.text), null)
            }
            is UiSetCheckedConfig -> Triple(config.target, NodeCommand.ToggleChecked, config.checked)
            else -> throw IllegalArgumentException("CONFIG")
        }
        requireNotNull(target) { "TARGET_REQUIRED" }
        val app = target.primary.packageName
        require(app in metadata.execution.allowedPackages) { "PACKAGE_NOT_ALLOWED" }
        require(target.supportsNodes(app)) { "LOCATOR" }
        val policy = action.policy ?: ActionPolicy()
        require((policy.preconditions + policy.postconditions).all { it.supportedIn(app) }) { "PREDICATE" }
        require(policy.retry.maxAttempts == 1 && policy.onFailure == FailurePolicy.STOP &&
            policy.evidence == EvidencePolicy.NONE && policy.resumePreconditions.isEmpty() &&
            (policy.timeoutMs == null || policy.timeoutMs in 100L..300_000L) &&
            policy.stabilityWindowMs(isAssertion = false) in 0L..5_000L
        ) { "POLICY" }
        return Prepared(target, app, policy, command, checked)
    }

    private data class Resolved(val screen: ScreenSnapshot, val node: UiNode)

    private data class Prepared(
        val target: TargetSpec,
        val app: String,
        val policy: ActionPolicy,
        val command: NodeCommand,
        val checked: Boolean?,
    ) {
        fun matches(node: UiNode): Truth {
            val equals = when (command) {
                is NodeCommand.SetText -> node.text?.let { it == command.text }
                NodeCommand.ToggleChecked -> node.checked?.let { it == checked }
                NodeCommand.Focus, NodeCommand.ShowOnScreen, is NodeCommand.Scroll -> null
            }
            return when (equals) {
                true -> Truth.TRUE
                false -> Truth.FALSE
                null -> Truth.UNKNOWN
            }
        }
    }

    private fun dispatchFailure(result: UiResult.Failed, action: Action): ActionResult =
        if (result.reason == UiFailure.OUTCOME_UNKNOWN) uncertain(action) else failure(result.reason)

    private fun uncertain(action: Action) = ActionResult.Failure(RunContext.uiOutcomeUnknown(action))
    private fun failure(reason: Any) = ActionResult.Failure(LogText.of("ui_node_change_failed", reason))

    companion object {
        const val NOTE_STATE_ALREADY_SET = "ui_node_state_already_set"
        const val NOTE_NODE_STATE_VERIFIED = "ui_node_state_verified"
    }
}
