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
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.core.flowschema.WindowKind
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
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
        var matchedSince: TimeSource.Monotonic.ValueTimeMark? = null
        val stableMs = policy.stabilityWindowMs(isAssertion = false)
        while (true) {
            val sample = when (val current = driver.observe(app)) {
                is UiResult.Available -> current.value.evaluate(policy.postconditions, app)
                is UiResult.Failed -> Truth.UNKNOWN
            }
            onSample(sample)
            if (sample == Truth.TRUE) {
                val since = matchedSince ?: TimeSource.Monotonic.markNow().also { matchedSince = it }
                if (since.elapsedNow().inWholeMilliseconds >= stableMs) return
            } else {
                matchedSince = null
            }
            delay(VERIFICATION_INTERVAL_MS)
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
        private const val VERIFICATION_INTERVAL_MS = 100L
    }
}

private enum class Truth { TRUE, FALSE, UNKNOWN }

private fun TargetSpec.supportsNodes(packageName: String): Boolean =
    (occurrence ?: 0) >= 0 && (listOf(primary) + alternatives).all {
        it is Locator.Node && it.window == WindowKind.APP && it.packageName == packageName &&
            it.ancestor == null && it.descendant == null && it.within == null
    }

private fun UiPredicate.supportedIn(packageName: String): Boolean = when (this) {
    is UiPredicate.AppForeground -> this.packageName == packageName
    is UiPredicate.ForTarget -> target.supportsNodes(packageName)
    UiPredicate.ScreenUnlocked -> true
    is UiPredicate.RegionStable -> false
}

private fun ScreenSnapshot.accepts(predicates: List<UiPredicate>, app: String): Boolean =
    evaluate(predicates, app) == Truth.TRUE

private fun ScreenSnapshot.evaluate(predicates: List<UiPredicate>, app: String): Truth {
    if (identity.packageName != app) return Truth.UNKNOWN
    var unknown = false
    for (predicate in predicates) {
        val result = when (predicate) {
            is UiPredicate.AppForeground -> (identity.packageName == predicate.packageName).truth()
            UiPredicate.ScreenUnlocked -> Truth.TRUE
            is UiPredicate.ForTarget -> evaluateTarget(predicate)
            is UiPredicate.RegionStable -> Truth.UNKNOWN
        }
        if (result == Truth.FALSE) return Truth.FALSE
        if (result == Truth.UNKNOWN) unknown = true
    }
    return if (unknown) Truth.UNKNOWN else Truth.TRUE
}

private fun ScreenSnapshot.evaluateTarget(predicate: UiPredicate.ForTarget): Truth =
    when (val matched = NodeSelector.resolve(this, predicate.target)) {
        is UiResult.Available -> {
            val node = matched.value.node
            when (predicate) {
                is UiPredicate.TargetPresent -> Truth.TRUE
                is UiPredicate.TargetAbsent -> Truth.FALSE
                is UiPredicate.TargetEnabled -> node.enabled.truth()
                is UiPredicate.TextEquals -> node.text?.let { (it == predicate.value).truth() } ?: Truth.UNKNOWN
                is UiPredicate.CheckedEquals -> node.checked?.let { (it == predicate.value).truth() } ?: Truth.UNKNOWN
            }
        }
        is UiResult.Failed -> if (matched.reason == UiFailure.NOT_FOUND && matched.candidateCount == 0) {
            when (predicate) {
                is UiPredicate.TargetPresent -> Truth.FALSE
                is UiPredicate.TargetAbsent -> Truth.TRUE
                else -> Truth.UNKNOWN
            }
        } else Truth.UNKNOWN
    }

private fun Boolean.truth() = if (this) Truth.TRUE else Truth.FALSE
private fun failure(reason: Any) = ActionResult.Failure(LogText.of("ui_tap_failed", reason))
private fun uncertain(action: Action) = ActionResult.Failure(LogText.of("ui_tap_outcome_unknown", action.id))
