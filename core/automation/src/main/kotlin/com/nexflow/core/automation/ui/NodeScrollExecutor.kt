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
import com.nexflow.core.flowschema.ScrollDirection
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiScrollToConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/** Searches one explicit scroll container. A scroll only advances after observing real progress. */
class NodeScrollExecutor(private val driver: UiNodeDriver) : ActionPreflight {
    override val supportedType = ActionType.UI_SCROLL_TO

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
        val lastRead = LastRead()
        return withTimeoutOrNull(step.policy.timeoutMs ?: 15_000) {
            var current = driver.observe(step.app).also(lastRead::record)
            for (index in 0..step.maxScrolls) {
                if (current is UiResult.Failed) return@withTimeoutOrNull fail(current.reason)
                val screen = (current as UiResult.Available).value
                if (!screen.accepts(step.policy.preconditions, step.app)) {
                    return@withTimeoutOrNull fail(UiFailure.PRECONDITION_FAILED)
                }
                val container = NodeSelector.resolve(screen, step.container)
                if (container is UiResult.Failed) return@withTimeoutOrNull fail(container.reason)
                val parent = (container as UiResult.Available).value.node
                if (!parent.visible || !parent.enabled) return@withTimeoutOrNull fail(UiFailure.TARGET_NOT_ACTIONABLE)

                when (val target = NodeSelector.resolve(screen, step.target) { it.isVisibleDescendantOf(parent) }) {
                    is UiResult.Available -> return@withTimeoutOrNull ActionResult.Success
                    is UiResult.Failed -> if (target.reason != UiFailure.NOT_FOUND) return@withTimeoutOrNull fail(target.reason)
                }
                if (index == step.maxScrolls) return@withTimeoutOrNull fail("SCROLL_LIMIT")

                val fingerprint = screen.visibleContentFingerprint(parent)
                run.recordDispatchIntent(action)
                when (val sent = driver.perform(
                    screen, step.container, NodeCommand.Scroll(step.direction),
                    acceptsFreshSnapshot = { it.accepts(step.policy.preconditions, step.app) },
                    onDispatchStarted = { run.markUiDispatch(action) },
                )) {
                    is UiResult.Available -> Unit
                    is UiResult.Failed -> return@withTimeoutOrNull when (sent.reason) {
                        UiFailure.OUTCOME_UNKNOWN -> uncertain(action)
                        UiFailure.DISPATCH_REJECTED -> fail("SCROLL_BOUNDARY")
                        else -> fail(sent.reason)
                    }
                }

                var seenUnchanged = false
                val progressed = withTimeoutOrNull(PROGRESS_TIMEOUT_MS) progress@{
                    while (true) {
                        when (val observed = driver.observe(step.app).also(lastRead::record)) {
                            is UiResult.Available -> {
                                val latest = observed.value
                                if (!screen.identity.sameWindow(latest.identity)) return@progress null
                                val newContainer = NodeSelector.resolve(latest, step.container)
                                if (newContainer is UiResult.Available) {
                                    if (latest.visibleContentFingerprint(newContainer.value.node) != fingerprint) {
                                        return@progress observed
                                    }
                                    seenUnchanged = true
                                }
                            }
                            is UiResult.Failed -> if (observed.reason != UiFailure.STALE_SNAPSHOT) seenUnchanged = false
                        }
                        delay(100)
                    }
                    @Suppress("UNREACHABLE_CODE")
                    null
                }
                if (progressed == null) return@withTimeoutOrNull if (seenUnchanged) fail("SCROLL_NO_PROGRESS") else uncertain(action)
                current = progressed
                run.finishStep()
            }
            fail("SCROLL_LIMIT")
        } ?: if (run.pendingUiDispatch != null) uncertain(action) else driver.timedOut(lastRead)
    }

    private fun prepare(flow: Flow, action: Action): Prepared {
        val metadata = requireNotNull(flow.metadata) { "FLOW_FORMAT" }
        require(flow.schemaVersion == 2) { "FLOW_FORMAT" }
        val config = try {
            V2Actions.decode(action.type.name, action.configJson, "/actions/${action.id}/config") as UiScrollToConfig
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("CONFIG")
        }
        val target = requireNotNull(config.target) { "TARGET_REQUIRED" }
        val container = requireNotNull(config.container) { "CONTAINER_REQUIRED" }
        val app = target.primary.packageName
        require(app in metadata.execution.allowedPackages) { "PACKAGE_NOT_ALLOWED" }
        require(target.supportsNodes(app) && container.supportsNodes(app) && !config.allowGestureFallback) { "LOCATOR" }
        val policy = action.policy ?: ActionPolicy()
        require(policy.preconditions.all { it.supportedIn(app) }) { "PREDICATE" }
        require(policy.retry.maxAttempts == 1 && policy.onFailure == FailurePolicy.STOP &&
            policy.evidence == EvidencePolicy.NONE && policy.postconditions.isEmpty() && policy.resumePreconditions.isEmpty() &&
            (policy.timeoutMs == null || policy.timeoutMs in 100L..300_000L)
        ) { "POLICY" }
        require(config.maxScrolls in 1..100) { "CONFIG" }
        return Prepared(app, target, container, policy, config.direction, config.maxScrolls)
    }

    private data class Prepared(
        val app: String,
        val target: TargetSpec,
        val container: TargetSpec,
        val policy: ActionPolicy,
        val direction: ScrollDirection,
        val maxScrolls: Int,
    )

    private fun message(reason: Any) = LogText.of("ui_node_change_failed", reason)
    private fun fail(reason: Any) = ActionResult.Failure(message(reason))
    private fun uncertain(action: Action) = ActionResult.Failure(RunContext.uiOutcomeUnknown(action))

    private companion object {
        const val PROGRESS_TIMEOUT_MS = 1_000L
    }
}

private fun ScreenIdentity.sameWindow(other: ScreenIdentity): Boolean =
    copy(revision = other.revision) == other

private fun UiNode.isVisibleDescendantOf(parent: UiNode): Boolean =
    visible && path.size > parent.path.size && path.take(parent.path.size) == parent.path

private fun ScreenSnapshot.visibleContentFingerprint(parent: UiNode): Int =
    nodes.asSequence().filter { it.isVisibleDescendantOf(parent) }.fold(1) { hash, node -> 31 * hash + node.hashCode() }
