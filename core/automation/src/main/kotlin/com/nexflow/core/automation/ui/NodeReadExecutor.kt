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
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.WindowKind
import com.nexflow.core.flowschema.QueryProperty
import com.nexflow.core.flowschema.QuerySource
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.UiAssertConfig
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiQueryConfig
import com.nexflow.core.flowschema.UiWaitConfig
import com.nexflow.core.flowschema.V2ActionConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

data class RecognizedUiText(val text: String, val bounds: UiBounds)

fun interface UiTextReader {
    suspend fun resolve(snapshot: ScreenSnapshot, target: TargetSpec): UiResult<RecognizedUiText>
}

fun interface UiRegionReader {
    /** Returns fingerprints for all requested regions, in order, from one verified frame. */
    suspend fun read(snapshot: ScreenSnapshot, regions: List<Region>): UiResult<List<String>>
}

/** Executes read-only UI steps under the run's existing screen lease. */
class NodeReadExecutor(
    override val supportedType: ActionType,
    private val driver: UiNodeDriver,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val textReader: UiTextReader? = null,
    private val regionReader: UiRegionReader? = null,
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
        val regions = policy.preconditions.filterIsInstance<UiPredicate.RegionStable>().map { it.roi }.distinct()
        val regionStability = regionReader?.takeIf { regions.isNotEmpty() }?.let { RegionStability(it, regions) }
        val lastRead = LastRead()
        return when (config) {
            is UiQueryConfig -> query(run, variables, config, app, policy)
            UiAssertConfig -> withTimeoutOrNull(policy.timeoutMs ?: DEFAULT_TIMEOUT_MS) {
                val initial = observePredicates(run.flow, app, policy.preconditions, regionStability, lastRead)
                val observed = if (regionStability?.hasBaseline == true) {
                    delay(VISUAL_SAMPLE_INTERVAL_MS)
                    observePredicates(run.flow, app, policy.preconditions, regionStability, lastRead)
                } else initial
                when (observed) {
                    Truth.TRUE -> ActionResult.Success
                    Truth.FALSE -> failure("ASSERTION_FAILED")
                    Truth.UNKNOWN -> failure("OBSERVATION_UNKNOWN")
                }
            } ?: timedOut(lastRead)
            is UiWaitConfig -> withTimeoutOrNull(policy.timeoutMs ?: DEFAULT_TIMEOUT_MS) {
                val expected = if (config.expectedResult) Truth.TRUE else Truth.FALSE
                val interval = if (regionStability == null) 100L else VISUAL_SAMPLE_INTERVAL_MS
                awaitStableTruth(expected, policy.stabilityWindowMs(isAssertion = false), clock, interval) {
                    observePredicates(run.flow, app, policy.preconditions, regionStability, lastRead)
                }
                ActionResult.Success
            } ?: timedOut(lastRead)
            else -> failure("CONFIG")
        }
    }

    private suspend fun observePredicates(
        flow: Flow,
        app: String,
        predicates: List<UiPredicate>,
        regionStability: RegionStability?,
        lastRead: LastRead,
    ): Truth {
        val observed = driver.observe(app)
        lastRead.outcome = (observed as? UiResult.Failed)?.reason?.name ?: NOT_MET
        if (observed is UiResult.Failed && regionStability != null) {
            regionStability.reset()
            return Truth.UNKNOWN
        }
        if (observed is UiResult.Failed || predicates.all { it.supportedIn(app) }) return observed.evaluate(predicates, app)
        val snapshot = (observed as UiResult.Available).value
        if (snapshot.identity.packageName != app) {
            regionStability?.reset()
            return Truth.UNKNOWN
        }
        val regions = regionStability?.sample(snapshot) ?: Truth.TRUE
        if (regions != Truth.TRUE) return regions
        var unknown = false
        for (predicate in predicates) {
            val truth = when {
                predicate is UiPredicate.RegionStable -> continue
                predicate.supportedIn(app) -> snapshot.evaluate(listOf(predicate), app)
                else -> evaluateVisual(snapshot, predicate as UiPredicate.ForTarget)
            }
            if (truth == Truth.FALSE) return Truth.FALSE
            if (truth == Truth.UNKNOWN) unknown = true
        }
        return if (unknown) Truth.UNKNOWN else Truth.TRUE
    }

    private suspend fun evaluateVisual(snapshot: ScreenSnapshot, predicate: UiPredicate.ForTarget): Truth {
        val target = predicate.target
        val result = when (target.primary) {
            is Locator.Ocr -> textReader?.resolve(snapshot, target)
            else -> null
        }
        return when (result) {
            is UiResult.Available -> when (predicate) {
                is UiPredicate.TargetPresent -> Truth.TRUE
                is UiPredicate.TargetAbsent -> Truth.FALSE
                is UiPredicate.TextEquals -> {
                    val found = result.value as? RecognizedUiText ?: return Truth.UNKNOWN
                    if (found.text == predicate.value) Truth.TRUE else Truth.FALSE
                }
                else -> Truth.UNKNOWN
            }
            is UiResult.Failed -> if (result.reason == UiFailure.NOT_FOUND && result.candidateCount == 0) {
                when (predicate) {
                    is UiPredicate.TargetPresent -> Truth.FALSE
                    is UiPredicate.TargetAbsent -> Truth.TRUE
                    else -> Truth.UNKNOWN
                }
            } else Truth.UNKNOWN
            null -> Truth.UNKNOWN
        }
    }

    private fun visualPredicateSupported(predicate: UiPredicate, app: String): Boolean {
        if (predicate is UiPredicate.RegionStable) {
            return regionReader != null && predicate.packageName == app && predicate.window == WindowKind.APP
        }
        if (predicate !is UiPredicate.ForTarget) return false
        val target = predicate.target
        return when (predicate) {
            is UiPredicate.TargetPresent, is UiPredicate.TargetAbsent ->
                supportsOcr(target, app)
            is UiPredicate.TextEquals -> supportsOcr(target, app)
            else -> false
        }
    }

    private fun supportsOcr(target: TargetSpec, app: String): Boolean =
        textReader != null && (listOf(target.primary) + target.alternatives).all {
            it is Locator.Ocr && it.packageName == app && it.window == WindowKind.APP &&
                (it.anchor == null || TargetSpec(checkNotNull(it.anchor)).supportsNodes(app))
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
                    else if (config.source == QuerySource.OCR) readText(snapshot, config) else readValue(snapshot, config)
                }
            }
        } ?: QueryValue(status = "TIMEOUT")

        val value = sample.value?.takeIf { it.length <= FlowInterpreter.MAX_VARIABLE_LENGTH }
        val code = if (sample.value != null && value == null) "OUTPUT_TOO_LARGE" else sample.status
        if (value != null) outputs.commit(output, value, variables)
        if (status != null) outputs.commit(status, code, variables)
        return if (value != null) ActionResult.Success else failure(code)
    }

    private suspend fun readText(snapshot: ScreenSnapshot, config: UiQueryConfig): QueryValue =
        when (val result = checkNotNull(textReader).resolve(snapshot, checkNotNull(config.target))) {
            is UiResult.Failed -> QueryValue(
                value = if (config.property == QueryProperty.EXISTS && result.reason == UiFailure.NOT_FOUND &&
                    result.candidateCount == 0
                ) "false" else null,
                status = result.reason.name,
            )
            is UiResult.Available -> QueryValue(
                value = if (config.property == QueryProperty.EXISTS) "true" else result.value.text,
                status = "SUCCESS",
            )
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
        require(policy.preconditions.all {
            it.supportedIn(app) || config !is UiQueryConfig && visualPredicateSupported(it, app)
        }) { "PREDICATE" }
        require(policy.postconditions.isEmpty() && policy.resumePreconditions.isEmpty() &&
            policy.retry.maxAttempts == 1 && policy.evidence == EvidencePolicy.NONE &&
            policy.onFailure == FailurePolicy.STOP && policy.stabilityWindowMs(config == UiAssertConfig) in 0L..5_000L &&
            (policy.timeoutMs == null || policy.timeoutMs in 100L..300_000L)
        ) { "POLICY" }

        when (config) {
            is UiQueryConfig -> {
                when (config.source) {
                    QuerySource.NODE -> require(target?.supportsNodes(app) == true) { "LOCATOR" }
                    QuerySource.OCR -> {
                        require(target != null && supportsOcr(target, app) &&
                            config.property in setOf(QueryProperty.TEXT, QueryProperty.EXISTS)
                        ) { "LOCATOR" }
                    }
                }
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

    private class RegionStability(private val reader: UiRegionReader, private val regions: List<Region>) {
        private var baseline: Pair<ScreenIdentity, List<String>>? = null
        val hasBaseline: Boolean get() = baseline != null

        fun reset() {
            baseline = null
        }

        suspend fun sample(snapshot: ScreenSnapshot): Truth {
            val pixels = (reader.read(snapshot, regions) as? UiResult.Available)?.value
            if (pixels == null || pixels.size != regions.size) {
                reset()
                return Truth.UNKNOWN
            }
            // Revisions must match within each capture. Across frames the regions can remain
            // stable even when accessibility reports a change elsewhere in the same window.
            val identity = snapshot.identity.copy(revision = 0)
            val previous = baseline
            baseline = identity to pixels
            if (previous?.first != identity) return Truth.UNKNOWN
            return if (previous.second == pixels) Truth.TRUE else Truth.FALSE
        }
    }

    private data class Prepared(val config: V2ActionConfig, val app: String, val policy: ActionPolicy)

    /** How the most recent screen read ended: a [UiFailure] name, or [NOT_MET] for a read that worked. */
    private class LastRead {
        var outcome: String? = null
    }

    /**
     * A wait that ran out of time is the failure people most need explained: was the app never in
     * front, was the screen unreadable, or was it simply not showing the target. Who is in front is
     * asked once, now, since [UiNodeDriver.observe] only reports that it was not the expected app.
     */
    private suspend fun timedOut(lastRead: LastRead): ActionResult.Failure {
        val front = withTimeoutOrNull(FOREGROUND_LOOKUP_MS) { driver.foregroundPackage() }
        return ActionResult.Failure(LogText.of("ui_read_timeout", front ?: "?", lastRead.outcome ?: "NONE"))
    }
    private data class QueryValue(val value: String? = null, val status: String)

    private fun failure(reason: String) = ActionResult.Failure(LogText.of("ui_read_failed", reason))

    private companion object {
        const val DEFAULT_TIMEOUT_MS = 10_000L
        const val VISUAL_SAMPLE_INTERVAL_MS = 1_000L
        const val FOREGROUND_LOOKUP_MS = 1_000L
        const val NOT_MET = "NOT_MET"
    }
}
