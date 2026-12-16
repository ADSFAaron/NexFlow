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
import com.nexflow.core.flowschema.GestureStroke
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiGestureConfig
import com.nexflow.core.flowschema.UiLongPressConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Delivers one guarded Android gesture and verifies its postconditions when requested. */
class UiGestureExecutor(
    override val supportedType: ActionType,
    private val driver: UiNodeDriver,
) : ActionPreflight {
    init {
        require(supportedType == ActionType.UI_LONG_PRESS || supportedType == ActionType.UI_GESTURE)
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
        var latest: Truth? = null
        val lastRead = LastRead()
        val result = withTimeoutOrNull(step.policy.timeoutMs ?: (step.durationMs + 10_000)) {
            // The element the gesture is anchored to may be present before it is usable; see [awaitActionable].
            val located = awaitActionable(run, reveal = {
                driver.revealTarget(step.app, step.guard) { it.accepts(step.policy.preconditions, step.app) }
            }) {
                when (val observed = driver.observe(step.app)) {
                    is UiResult.Failed -> observed
                    is UiResult.Available -> {
                        val screen = observed.value
                        if (!screen.accepts(step.policy.preconditions, step.app)) {
                            UiResult.Failed(UiFailure.PRECONDITION_FAILED)
                        } else when (val match = NodeSelector.resolve(screen, step.guard)) {
                            is UiResult.Failed -> match
                            is UiResult.Available -> {
                                val node = match.value.node
                                if (!node.visible || !node.enabled) UiResult.Failed(UiFailure.TARGET_NOT_ACTIONABLE)
                                else UiResult.Available(screen to node)
                            }
                        }
                    }
                }.also(lastRead::record)
            }
            if (located is UiResult.Failed) return@withTimeoutOrNull fail(located.reason)
            val (screen, guard) = (located as UiResult.Available).value
            val strokes = step.strokes(screen.identity, guard.bounds) ?: return@withTimeoutOrNull fail("GEOMETRY")

            run.recordDispatchIntent(action)
            when (val dispatched = driver.gesture(
                screen, step.guard, strokes,
                acceptsFreshSnapshot = { it.accepts(step.policy.preconditions, step.app) },
                onDispatchStarted = { run.markUiDispatch(action) },
            )) {
                is UiResult.Available -> Unit
                is UiResult.Failed -> return@withTimeoutOrNull if (dispatched.reason == UiFailure.OUTCOME_UNKNOWN) {
                    uncertain(action)
                } else fail(dispatched.reason)
            }
            if (step.policy.postconditions.isEmpty()) return@withTimeoutOrNull ActionResult.Completed(NOTE_GESTURE_DISPATCHED)

            awaitStableTruth(Truth.TRUE, step.policy.stabilityWindowMs(isAssertion = false), TimeSource.Monotonic) {
                driver.observe(step.app).evaluate(step.policy.postconditions, step.app).also { latest = it }
            }
            ActionResult.Completed(NOTE_GESTURE_VERIFIED)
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
        val step = when (config) {
            is UiLongPressConfig -> {
                require(config.durationMs in 100L..10_000L) { "GESTURE_DURATION" }
                Prepared(requireNotNull(config.target) { "TARGET_REQUIRED" }, policy, config.durationMs)
            }
            is UiGestureConfig -> {
                val gesture = requireNotNull(config.gesture) { "GESTURE_REQUIRED" }
                val node = gesture.screenGuard as? Locator.Node ?: throw IllegalArgumentException("GUARD")
                require(node.packageName == gesture.packageName && node.window == gesture.window &&
                    (!node.resourceId.isNullOrBlank() || node.text != null || node.contentDescription != null)
                ) { "GUARD" }
                require(gesture.strokes.size in 1..20 &&
                    gesture.strokes.sumOf { it.path.size.toLong() } <= 1_000 &&
                    gesture.strokes.all { it.path.isNotEmpty() && it.startMs in 0L..59_999L &&
                        it.durationMs in 1L..60_000L - it.startMs }
                ) { "GESTURE_LIMIT" }
                Prepared(TargetSpec(node), policy, gesture.strokes.maxOf { it.startMs + it.durationMs }, gesture.strokes)
            }
            else -> throw IllegalArgumentException("CONFIG")
        }

        require(step.app in metadata.execution.allowedPackages) { "PACKAGE_NOT_ALLOWED" }
        require(step.guard.supportsNodes(step.app)) { "LOCATOR" }
        require((policy.preconditions + policy.postconditions).all { it.supportedIn(step.app) }) { "PREDICATE" }
        require(policy.retry.maxAttempts == 1 && policy.onFailure == FailurePolicy.STOP &&
            policy.evidence == EvidencePolicy.NONE && policy.resumePreconditions.isEmpty() &&
            (policy.timeoutMs == null || policy.timeoutMs in 100L..300_000L) &&
            policy.stabilityWindowMs(isAssertion = false) in 0L..5_000L
        ) { "POLICY" }
        return step
    }

    private data class Prepared(
        val guard: TargetSpec,
        val policy: ActionPolicy,
        val durationMs: Long,
        val recorded: List<GestureStroke>? = null,
    ) {
        val app: String get() = guard.primary.packageName

        fun strokes(identity: ScreenIdentity, element: UiBounds): List<DisplayStroke>? {
            val display = identity.displayBounds ?: return null
            if (identity.displayId != 0 || !display.hasArea()) return null
            val exported = recorded
            if (exported == null) {
                val point = CoordinateMapper.contentPoint(GesturePoint(0.5, 0.5), element) ?: return null
                if (!point.inBounds(display) || !point.inBounds(identity.bounds)) return null
                return listOf(DisplayStroke(listOf(point), 0, durationMs))
            }
            return exported.map { stroke ->
                val path = stroke.path.map { point ->
                    CoordinateMapper.gesturePoint(point, stroke.coordinateSpace, stroke.sourceGeometry, identity)
                        ?: return null
                }
                DisplayStroke(path, stroke.startMs, stroke.durationMs)
            }
        }
    }

    private fun message(reason: Any) = LogText.of("ui_node_change_failed", reason)
    private fun fail(reason: Any) = ActionResult.Failure(message(reason))
    private fun uncertain(action: Action) = ActionResult.Failure(RunContext.uiOutcomeUnknown(action))

    companion object {
        const val NOTE_GESTURE_DISPATCHED = "ui_gesture_dispatched"
        const val NOTE_GESTURE_VERIFIED = "ui_gesture_verified"
    }
}
