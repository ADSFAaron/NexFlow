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
import com.nexflow.core.flowschema.GesturePoint
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.WindowKind
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Dispatches one guarded node action or coordinate tap with optional screen verification. */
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
            val tapped = dispatchWithFreshSnapshot(run, action, app, config, target, policy)
            if (tapped is UiResult.Failed) {
                val uncertainDispatch = tapped.reason == UiFailure.OUTCOME_UNKNOWN ||
                    tapped.reason == UiFailure.STALE_SNAPSHOT && run.pendingUiDispatch != null
                return@withTimeoutOrNull if (uncertainDispatch) uncertain(action) else failure(tapped.reason)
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

    /**
     * A recorded tap is preceded by a wait that only proves the node is *present*; a tap also needs
     * it visible, enabled and clickable (itself or an ancestor). A page that has just drawn its
     * text, or a button that is still enabling, passes the first and not yet the second, and the
     * same step then succeeds a moment later. Nothing has been sent to Android in that case, so
     * looking again is safe; the last answer is reported if the target never becomes actionable.
     */
    private suspend fun dispatchWithFreshSnapshot(
        run: RunContext,
        action: Action,
        app: String,
        config: UiTapConfig,
        target: TargetSpec,
        policy: ActionPolicy,
    ): UiResult<*> {
        var looks = 1
        while (true) {
            val result = dispatchOnce(run, action, app, config, target, policy)
            val waitable = result is UiResult.Failed && result.reason == UiFailure.TARGET_NOT_ACTIONABLE &&
                run.pendingUiDispatch == null
            if (!waitable || looks >= ACTIONABLE_LOOKS) return result
            looks++
            delay(ACTIONABLE_POLL_MS)
        }
    }

    private suspend fun dispatchOnce(
        run: RunContext,
        action: Action,
        app: String,
        config: UiTapConfig,
        target: TargetSpec,
        policy: ActionPolicy,
    ): UiResult<*> {
        var originalIdentity: ScreenIdentity? = null
        for (attempt in 1..MAX_OBSERVATIONS) {
            val observed = driver.observe(app)
            if (observed is UiResult.Failed) return observed
            val snapshot = (observed as UiResult.Available).value
            val previous = originalIdentity
            if (previous != null && (snapshot.identity.windowId != previous.windowId ||
                    snapshot.identity.serviceEpoch != previous.serviceEpoch)
            ) return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
            originalIdentity = snapshot.identity
            if (!snapshot.accepts(policy.preconditions, app)) {
                return UiResult.Failed(UiFailure.PRECONDITION_FAILED)
            }

            val result = dispatch(run, action, snapshot, config, target, policy)
            // These probes only replace stale evidence from before Android received anything.
            if (result !is UiResult.Failed || result.reason != UiFailure.STALE_SNAPSHOT ||
                run.pendingUiDispatch != null || attempt == MAX_OBSERVATIONS
            ) return result
            delay(50)
        }
        return UiResult.Failed(UiFailure.STALE_SNAPSHOT)
    }

    private suspend fun dispatch(
        run: RunContext,
        action: Action,
        snapshot: ScreenSnapshot,
        config: UiTapConfig,
        target: TargetSpec,
        policy: ActionPolicy,
    ): UiResult<*> {
        val app = target.primary.packageName
        val accepts: (ScreenSnapshot) -> Boolean = { it.accepts(policy.preconditions, app) }
        val mark: () -> Unit = { run.markUiDispatch(action) }
        val coordinate = target.primary as? Locator.Point
        if (coordinate != null) {
            val point = CoordinateMapper.gesturePoint(
                GesturePoint(coordinate.x, coordinate.y), coordinate.coordinateSpace, coordinate.sourceGeometry, snapshot.identity,
            ) ?: return UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
            run.recordDispatchIntent(action)
            return driver.gesture(
                snapshot, TargetSpec(coordinate.screenGuard), listOf(DisplayStroke(listOf(point), 0, 50)), accepts, mark,
            )
        }
        if (config.allowCenterTap) {
            when (val matched = NodeSelector.resolve(snapshot, target)) {
                is UiResult.Failed -> return matched
                is UiResult.Available -> {
                    val node = matched.value.node
                    if (NodeSelector.clickTarget(snapshot, node, config.allowClickableAncestor) == null) {
                        val point = CoordinateMapper.contentPoint(GesturePoint(0.5, 0.5), node.bounds)
                        val display = snapshot.identity.displayBounds
                        if (!node.enabled || !node.visible || point == null || display == null ||
                            !point.inBounds(display) || !point.inBounds(snapshot.identity.bounds)
                        ) return UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)

                        run.recordDispatchIntent(action)
                        return driver.gesture(snapshot, target, listOf(DisplayStroke(listOf(point), 0, 50)), accepts, mark)
                    }
                }
            }
        }
        run.recordDispatchIntent(action)
        return driver.tap(snapshot, target, config.allowClickableAncestor, accepts, mark)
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
        val point = target.primary as? Locator.Point
        if (point == null) {
            if (!target.supportsNodes(app)) return rejected("LOCATOR")
        } else {
            val guard = point.screenGuard as? Locator.Node ?: return rejected("LOCATOR")
            if (target.alternatives.isNotEmpty() || target.occurrence != null || point.window != WindowKind.APP ||
                !TargetSpec(guard).supportsNodes(app) ||
                (guard.resourceId.isNullOrBlank() && guard.text == null && guard.contentDescription == null)
            ) return rejected("LOCATOR")
        }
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
        private const val MAX_OBSERVATIONS = 3
        /** 12 looks, 250 ms apart: about three seconds for a target that is present to become tappable. */
        private const val ACTIONABLE_LOOKS = 12
        private const val ACTIONABLE_POLL_MS = 250L
    }
}

private fun failure(reason: Any) = ActionResult.Failure(LogText.of("ui_tap_failed", reason))
private fun uncertain(action: Action) = ActionResult.Failure(LogText.of("ui_tap_outcome_unknown", action.id))
