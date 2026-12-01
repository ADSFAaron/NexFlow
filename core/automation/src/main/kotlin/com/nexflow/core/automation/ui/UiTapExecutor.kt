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
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Dispatches a single guarded NODE tap and optionally verifies its resulting screen. */
class UiTapExecutor(private val driver: UiNodeDriver) : ActionPreflight {
    override val supportedType = ActionType.UI_TAP

    override fun rejection(flow: Flow, action: Action): String? =
        prepare(flow, action).let { if (it is Preparation.Rejected) it.message else null }

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val run = currentCoroutineContext()[RunContext] ?: return failure("NO_RUN_CONTEXT")
        val prepared = prepare(run.flow, action)
        if (prepared is Preparation.Rejected) return ActionResult.Failure(prepared.message)
        val (config, target, policy) = prepared as Preparation.Ready
        val app = target.primary.packageName
        var lastVerification: Truth? = null

        val result = withTimeoutOrNull(policy.timeoutMs ?: DEFAULT_TIMEOUT_MS) {
            val observed = driver.observe(app)
            if (observed is UiResult.Failed) return@withTimeoutOrNull failure(observed.reason)
            val snapshot = (observed as UiResult.Available).value
            if (!snapshot.accepts(policy.preconditions, app)) {
                return@withTimeoutOrNull failure(UiFailure.PRECONDITION_FAILED)
            }

            run.recordDispatchIntent(action)
            val tapped = driver.tap(
                snapshot = snapshot,
                target = target,
                allowClickableAncestor = config.allowClickableAncestor,
                acceptsFreshSnapshot = { it.accepts(policy.preconditions, app) },
                onDispatchStarted = { run.markUiDispatch(action) },
            )
            if (tapped is UiResult.Failed) {
                return@withTimeoutOrNull if (tapped.reason == UiFailure.OUTCOME_UNKNOWN) uncertain(action)
                else failure(tapped.reason)
            }
            if (policy.postconditions.isEmpty()) return@withTimeoutOrNull ActionResult.Completed(NOTE_DISPATCHED)

            verify(app, policy) { lastVerification = it }
            ActionResult.Completed(NOTE_VERIFIED)
        }
        return result ?: when {
            run.pendingUiDispatch == null -> failure("TIMEOUT")
            lastVerification == Truth.FALSE -> failure("POSTCONDITION_FAILED")
            else -> uncertain(action)
        }
    }

    private suspend fun verify(app: String, policy: ActionPolicy, onSample: (Truth) -> Unit) {
        awaitStableTruth(Truth.TRUE, policy.stabilityWindowMs(isAssertion = false), TimeSource.Monotonic) {
            driver.observe(app).evaluate(policy.postconditions, app).also(onSample)
        }
    }

    private fun prepare(flow: Flow, action: Action): Preparation {
        fun rejected(reason: String) = Preparation.Rejected(LogText.of("ui_tap_unsupported", reason))
        if (flow.schemaVersion != 2 || flow.metadata == null) return rejected("FLOW_FORMAT")
        val config = try {
            V2Actions.decode(action.type.name, action.configJson, "/actions/${action.id}/config") as UiTapConfig
        } catch (_: IllegalArgumentException) {
            return rejected("CONFIG")
        }
        val target = config.target ?: return rejected("TARGET_REQUIRED")
        val app = target.primary.packageName
        if (app !in flow.metadata.execution.allowedPackages) return rejected("PACKAGE_NOT_ALLOWED")
        if (!target.supportsNodes(app) || config.allowCenterTap) return rejected("LOCATOR")
        val policy = action.policy ?: ActionPolicy()
        if (policy.retry.maxAttempts != 1 || policy.onFailure != FailurePolicy.STOP ||
            policy.evidence != EvidencePolicy.NONE || policy.resumePreconditions.isNotEmpty() ||
            (policy.timeoutMs != null && policy.timeoutMs !in 100L..300_000L) ||
            policy.stabilityWindowMs(isAssertion = false) !in 0L..5_000L
        ) return rejected("POLICY")
        if (!(policy.preconditions + policy.postconditions).all { it.supportedIn(app) }) {
            return rejected("PREDICATE")
        }
        return Preparation.Ready(config, target, policy)
    }

    private sealed interface Preparation {
        data class Ready(val config: UiTapConfig, val target: TargetSpec, val policy: ActionPolicy) : Preparation
        data class Rejected(val message: String) : Preparation
    }

    companion object {
        const val NOTE_DISPATCHED = "ui_tap_dispatched"
        const val NOTE_VERIFIED = "ui_tap_verified"
        const val UNKNOWN_RESULT = "ui_tap_outcome_unknown"
        private const val DEFAULT_TIMEOUT_MS = 10_000L
    }
}

private fun failure(reason: Any) = ActionResult.Failure(LogText.of("ui_tap_failed", reason))
private fun uncertain(action: Action) = ActionResult.Failure(LogText.of("ui_tap_outcome_unknown", action.id))
