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
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.EvidencePolicy
import com.nexflow.core.flowschema.FailurePolicy
import com.nexflow.core.flowschema.QueryProperty
import com.nexflow.core.flowschema.QuerySource
import com.nexflow.core.flowschema.UiAssertConfig
import com.nexflow.core.flowschema.UiQueryConfig
import com.nexflow.core.flowschema.UiWaitConfig
import com.nexflow.core.flowschema.V2ActionConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/** Executes the read-only NODE steps under the run's existing screen lease. */
class NodeReadExecutor(
    override val supportedType: ActionType,
    private val driver: UiNodeDriver,
    private val clock: TimeSource = TimeSource.Monotonic,
) : ActionPreflight {
    init {
        require(supportedType in setOf(ActionType.UI_QUERY, ActionType.UI_ASSERT, ActionType.UI_WAIT))
    }

    override fun rejection(flow: Flow, action: Action): String? =
        try {
            prepare(flow, action)
            null
        } catch (error: IllegalArgumentException) {
            LogText.of("ui_read_failed", error.message ?: "CONFIG")
        }

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val run = currentCoroutineContext()[RunContext] ?: return failure("NO_RUN_CONTEXT")
        val prepared = try {
            prepare(run.flow, action)
        } catch (error: IllegalArgumentException) {
            return failure(error.message ?: "CONFIG")
        }
        val (config, app, policy) = prepared
        return when (config) {
            is UiQueryConfig -> query(run, variables, config, app, policy)
            UiAssertConfig -> withTimeoutOrNull(policy.timeoutMs ?: DEFAULT_TIMEOUT_MS) {
                when (driver.observe(app).evaluate(policy.preconditions, app)) {
                    Truth.TRUE -> ActionResult.Success
                    Truth.FALSE -> failure("ASSERTION_FAILED")
                    Truth.UNKNOWN -> failure("OBSERVATION_UNKNOWN")
                }
            } ?: failure("TIMEOUT")
            is UiWaitConfig -> withTimeoutOrNull(policy.timeoutMs ?: DEFAULT_TIMEOUT_MS) {
                val expected = if (config.expectedResult) Truth.TRUE else Truth.FALSE
                awaitStableTruth(expected, policy.stabilityWindowMs(isAssertion = false), clock) {
                    driver.observe(app).evaluate(policy.preconditions, app)
                }
                ActionResult.Success
            } ?: failure("TIMEOUT")
            else -> failure("CONFIG")
        }
    }

    private suspend fun query(
        run: RunContext,
        variables: MutableMap<String, String>,
        config: UiQueryConfig,
        app: String,
        policy: ActionPolicy,
    ): ActionResult {
        val output = config.outputVariable
        val status = config.statusVariable
        val outputs = run.outputs
        outputs.invalidate(output)
        status?.let(outputs::invalidate)
        val type = if (config.property == QueryProperty.TEXT) VariableType.STRING else VariableType.BOOLEAN
        if (!outputs.supports(output, type) || status != null && !outputs.supports(status, VariableType.STRING)) {
            return failure("OUTPUT_TYPE")
        }

        val sample = withTimeoutOrNull(policy.timeoutMs ?: DEFAULT_TIMEOUT_MS) {
            when (val observed = driver.observe(app)) {
                is UiResult.Failed -> QueryValue(status = observed.reason.name)
                is UiResult.Available -> {
                    val snapshot = observed.value
                    if (!snapshot.accepts(policy.preconditions, app)) QueryValue(status = "PRECONDITION_FAILED")
                    else readValue(snapshot, config)
                }
            }
        } ?: QueryValue(status = "TIMEOUT")

        val value = sample.value?.takeIf { it.length <= FlowInterpreter.MAX_VARIABLE_LENGTH }
        val code = if (sample.value != null && value == null) "OUTPUT_TOO_LARGE" else sample.status
        if (value != null) outputs.commit(output, value, variables)
        if (status != null) outputs.commit(status, code, variables)
        return if (value != null) ActionResult.Success else failure(code)
    }

    private fun readValue(snapshot: ScreenSnapshot, config: UiQueryConfig): QueryValue =
        when (val result = NodeSelector.resolve(snapshot, checkNotNull(config.target))) {
            is UiResult.Failed -> {
                val absent = result.reason == UiFailure.NOT_FOUND && result.candidateCount == 0
                QueryValue(
                    value = if (config.property == QueryProperty.EXISTS && absent) "false" else null,
                    status = result.reason.name,
                )
            }
            is UiResult.Available -> {
                val node = result.value.node
                val value = when (config.property) {
                    QueryProperty.EXISTS -> "true"
                    QueryProperty.TEXT -> node.text
                    QueryProperty.CHECKED -> node.checked?.toString()
                    QueryProperty.ENABLED -> node.enabled.toString()
                    QueryProperty.SELECTED -> node.selected.toString()
                }
                QueryValue(value, if (value == null) "OBSERVATION_UNKNOWN" else "SUCCESS")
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
        val target = (config as? UiQueryConfig)?.target
        val packages = (policy.preconditions.mapNotNull { it.targetPackage() } + listOfNotNull(target?.primary?.packageName))
            .toSet()
        val app = if (packages.isEmpty()) metadata.execution.allowedPackages.singleOrNull() else packages.singleOrNull()
        require(app != null && app in metadata.execution.allowedPackages) { "PACKAGE_NOT_ALLOWED" }
        require(policy.preconditions.all { it.supportedIn(app) }) { "PREDICATE" }
        require(policy.postconditions.isEmpty() && policy.resumePreconditions.isEmpty() &&
            policy.retry.maxAttempts == 1 && policy.evidence == EvidencePolicy.NONE &&
            policy.onFailure == FailurePolicy.STOP && policy.stabilityWindowMs(config == UiAssertConfig) in 0L..5_000L &&
            (policy.timeoutMs == null || policy.timeoutMs in 100L..300_000L)
        ) { "POLICY" }

        when (config) {
            is UiQueryConfig -> {
                require(config.source == QuerySource.NODE && target?.supportsNodes(app) == true) { "LOCATOR" }
                require(config.outputVariable != config.statusVariable) { "OUTPUT_TYPE" }
            }
            UiAssertConfig, is UiWaitConfig -> {
                require(policy.preconditions.isNotEmpty()) { "PREDICATE" }
                require(config != UiAssertConfig || policy.stabilityWindowMs(isAssertion = true) == 0L) { "POLICY" }
            }
            else -> throw IllegalArgumentException("CONFIG")
        }
        return Prepared(config, app, policy)
    }

    private data class Prepared(val config: V2ActionConfig, val app: String, val policy: ActionPolicy)
    private data class QueryValue(val value: String? = null, val status: String)

    private fun failure(reason: String) = ActionResult.Failure(LogText.of("ui_read_failed", reason))

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
    }
}
