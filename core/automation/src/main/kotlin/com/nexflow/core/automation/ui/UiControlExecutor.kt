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
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.EvidencePolicy
import com.nexflow.core.flowschema.FailurePolicy
import com.nexflow.core.flowschema.UiGlobalActionConfig
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiWaitForUserConfig
import com.nexflow.core.flowschema.V2ActionConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Dispatches a supported system action or releases the screen at a user checkpoint. */
class UiControlExecutor(override val supportedType: ActionType, private val driver: UiNodeDriver) : ActionPreflight {
    init {
        require(supportedType == ActionType.UI_GLOBAL_ACTION || supportedType == ActionType.UI_WAIT_FOR_USER)
    }

    override fun rejection(flow: Flow, action: Action): String? = try {
        prepare(flow, action)
        null
    } catch (error: IllegalArgumentException) {
        message(error.message ?: "CONFIG")
    }

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val run = currentCoroutineContext()[RunContext] ?: return fail("NO_RUN_CONTEXT")
        val step = try {
            prepare(run.flow, action)
        } catch (error: IllegalArgumentException) {
            return fail(error.message ?: "CONFIG")
        }
        return when (val config = step.config) {
            is UiGlobalActionConfig -> global(run, action, step, config)
            is UiWaitForUserConfig -> waitForUser(run, step, config.message)
            else -> fail("CONFIG")
        }
    }

    private suspend fun waitForUser(run: RunContext, step: Prepared, guidance: String): ActionResult {
        val control = run.control ?: return fail("NO_RUN_CONTEXT")
        val policy = step.policy
        val checkMs = policy.timeoutMs ?: 10_000
        if (policy.preconditions.isNotEmpty() && withTimeoutOrNull(checkMs) {
                driver.observe(step.beforeApp).evaluate(policy.preconditions, step.beforeApp)
            } != Truth.TRUE
        ) return fail(UiFailure.PRECONDITION_FAILED)

        control.waitForUser(guidance)
        // Resumption has reacquired the device lease. Use a new observation rather than a
        // snapshot that may predate several other runs.
        return if (withTimeoutOrNull(checkMs) {
                driver.observe(step.afterApp).evaluate(policy.resumePreconditions, step.afterApp)
            } == Truth.TRUE
        ) ActionResult.Success else fail("RESUME_PRECONDITION_FAILED")
    }

    private suspend fun global(
        run: RunContext,
        action: Action,
        step: Prepared,
        config: UiGlobalActionConfig,
    ): ActionResult {
        val (policy, before, after) = step
        var latest: Truth? = null
        val lastRead = LastRead()
        val result = withTimeoutOrNull(policy.timeoutMs ?: 10_000) {
            val observed = driver.observe(before).also(lastRead::record)
            if (observed is UiResult.Failed) return@withTimeoutOrNull fail(observed.reason)
            val screen = (observed as UiResult.Available).value
            if (!screen.accepts(policy.preconditions, before)) return@withTimeoutOrNull fail(UiFailure.PRECONDITION_FAILED)
            run.recordDispatchIntent(action)
            val sent = driver.global(
                screen, config.action,
                acceptsFreshSnapshot = { it.accepts(policy.preconditions, before) },
                onDispatchStarted = { run.markUiDispatch(action) },
            )
            if (sent is UiResult.Failed) {
                return@withTimeoutOrNull if (sent.reason == UiFailure.OUTCOME_UNKNOWN) uncertain(action) else fail(sent.reason)
            }
            if (policy.postconditions.isEmpty()) return@withTimeoutOrNull ActionResult.Completed(NOTE_GLOBAL_DISPATCHED)

            awaitStableTruth(Truth.TRUE, policy.stabilityWindowMs(isAssertion = false), TimeSource.Monotonic) {
                driver.observe(after).evaluate(policy.postconditions, after).also { latest = it }
            }
            ActionResult.Completed(NOTE_GLOBAL_VERIFIED)
        }
        return result ?: when {
            run.pendingUiDispatch == null -> driver.timedOut(lastRead)
            latest == Truth.FALSE -> fail("POSTCONDITION_FAILED")
            else -> uncertain(action)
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
        val policy = action.policy ?: ActionPolicy()
        require(policy.retry.maxAttempts == 1 && policy.onFailure == FailurePolicy.STOP && policy.evidence == EvidencePolicy.NONE &&
            (policy.timeoutMs == null || policy.timeoutMs in 100L..300_000L) &&
            policy.stabilityWindowMs(isAssertion = false) in 0L..5_000L
        ) { "POLICY" }
        val allowed = metadata.execution.allowedPackages
        val subsequentPredicates = when (config) {
            is UiWaitForUserConfig -> {
                require(config.message.isNotBlank() && config.message.length <= 2_000) { "MESSAGE" }
                require(policy.resumePreconditions.isNotEmpty() && policy.postconditions.isEmpty()) { "RESUME_PREDICATE" }
                policy.resumePreconditions
            }
            is UiGlobalActionConfig -> {
                require(policy.resumePreconditions.isEmpty()) { "POLICY" }
                policy.postconditions
            }
            else -> throw IllegalArgumentException("CONFIG")
        }
        val defaultApp = allowed.singleOrNull()
        if (config is UiWaitForUserConfig && policy.preconditions.isEmpty()) {
            val resumeApp = packageFor(subsequentPredicates, allowed, defaultApp)
            return Prepared(policy, resumeApp, resumeApp, config)
        }
        val before = packageFor(policy.preconditions, allowed, defaultApp)
        val after = packageFor(subsequentPredicates, allowed, before)
        return Prepared(policy, before, after, config)
    }

    private fun packageFor(predicates: List<UiPredicate>, allowed: List<String>, fallback: String?): String {
        val referenced = predicates.mapNotNull { it.targetPackage() }.toSet()
        val resolved = if (referenced.isEmpty()) fallback else referenced.singleOrNull()
        require(resolved != null && resolved in allowed) { "PACKAGE_NOT_ALLOWED" }
        require(predicates.all { it.supportedIn(resolved) }) { "PREDICATE" }
        return resolved
    }

    private data class Prepared(
        val policy: ActionPolicy,
        val beforeApp: String,
        val afterApp: String,
        val config: V2ActionConfig,
    )

    private fun message(reason: Any) = LogText.of("ui_node_change_failed", reason)
    private fun fail(reason: Any) = ActionResult.Failure(message(reason))
    private fun uncertain(action: Action) = ActionResult.Failure(RunContext.uiOutcomeUnknown(action))

    companion object {
        const val NOTE_GLOBAL_DISPATCHED = "ui_global_dispatched"
        const val NOTE_GLOBAL_VERIFIED = "ui_global_verified"
    }
}
