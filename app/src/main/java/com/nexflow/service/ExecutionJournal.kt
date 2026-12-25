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
package com.nexflow.service

import androidx.room.withTransaction
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.execution.RunControlState
import com.nexflow.core.automation.execution.RunEvents
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.core.automation.interpreter.StepReport
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.local.entity.RunJournalEntity
import com.nexflow.data.local.entity.RunJournalStepEntity
import com.nexflow.data.store.SecretMask
import com.nexflow.data.toFlowJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import javax.inject.Inject
import javax.inject.Singleton

/** Local execution history needed to distinguish interrupted runs from unresolved side effects. */
@Singleton
class ExecutionJournal @Inject constructor(private val db: NexFlowDatabase) : RunEvents {
    private val dao = db.runJournalDao()
    private val startup = Mutex()
    private var reconciled = false

    suspend fun reconcile() = startup.withLock {
        if (!reconciled) {
            val now = System.currentTimeMillis()
            db.withTransaction {
                dao.reconcile(now)
                dao.prune(KEEP_RUNS, now - RETENTION_MS)
            }
            reconciled = true
        }
    }

    /** [mask] keeps credentials out of the saved copy of the flow, which diagnostic files include. */
    internal suspend fun begin(
        run: RunContext,
        startedAt: Long,
        triggerReason: String,
        mask: SecretMask = SecretMask.NONE,
    ) {
        reconcile()
        val frozen = withContext(Dispatchers.Default) {
            val json = FlowSerializer.encode(mask.blank(run.flow.toFlowJson()))
            FlowSerializer.checkDocumentBounds(json)
            val revision = RunDiagnostic.flowRevision(json)
            RunJournalEntity(
                run.id, run.flow.id, revision, json, triggerReason,
                startedAt, startedAt, RunPhase.QUEUED.name,
            )
        }
        dao.insert(frozen)
    }

    override suspend fun update(id: String, state: RunControlState) =
        dao.updatePhase(id, state.phase.name, state.reason?.take(StepCollector.MAX_TEXT), System.currentTimeMillis())

    override suspend fun dispatchIntent(id: String, actionId: String) {
        check(dao.markDispatchIntent(id, actionId, System.currentTimeMillis()) == 1) {
            "Run is no longer available"
        }
    }

    internal suspend fun startStep(id: String, actionId: String) {
        check(dao.startStep(id, actionId, System.currentTimeMillis()) == 1) { "Run is no longer available" }
    }

    internal suspend fun step(id: String, seq: Int, report: StepReport) = db.withTransaction {
        dao.appendStep(RunJournalStepEntity(
            id, seq, report.actionId, report.actionType.name, report.depth, report.iteration, report.status.name,
            report.note?.take(StepCollector.MAX_TEXT), report.errorMessage?.take(StepCollector.MAX_TEXT), report.durationMs,
        ))
        dao.endStep(id, report.actionId)
        if (!isUncertainUiResult(report.errorMessage)) dao.clearDispatchIntent(id, report.actionId)
        if (seq >= StepCollector.DEFAULT_LIMIT) {
            val firstTail = StepCollector.DEFAULT_LIMIT / 2
            dao.trimMiddle(id, firstTail, seq - (StepCollector.DEFAULT_LIMIT - firstTail))
        }
    }

    internal suspend fun finish(id: String, phase: RunPhase, reason: String?) = db.withTransaction {
        val now = System.currentTimeMillis()
        dao.updatePhase(id, phase.name, reason?.take(StepCollector.MAX_TEXT), now)
        if (phase != RunPhase.OUTCOME_UNKNOWN) dao.clearAnyDispatchIntent(id)
        dao.prune(KEEP_RUNS, now - RETENTION_MS)
    }

    internal fun observeDiagnosticAvailable(id: String) = dao.observeDiagnosticAvailable(id)

    internal suspend fun diagnostic(id: String): RunDiagnostic? = db.withTransaction {
        val run = dao.find(id) ?: return@withTransaction null
        if (run.phase !in TERMINAL_PHASES) return@withTransaction null
        val steps = dao.steps(id)
        val summary = buildJsonObject {
            put("run_id", run.id)
            put("flow_id", run.flowId)
            put("flow_revision", run.flowRevision)
            put("trigger_type", run.triggerReason)
            put("started_at_epoch_ms", run.startedAt)
            put("updated_at_epoch_ms", run.updatedAt)
            put("phase", run.phase)
            put("dropped_steps", steps.lastOrNull()?.let { (it.seq + 1 - steps.size).coerceAtLeast(0) } ?: 0)
            run.currentActionId?.let { put("current_action_id", it) }
            run.pendingActionId?.let { put("pending_action_id", it) }
            LogText.parse(run.reason)?.code?.let { put("reason_code", it) }
        }
        RunDiagnostic(run.flowJson, summary, steps.map { step ->
            buildJsonObject {
                put("seq", step.seq)
                put("action_id", step.actionId)
                put("action_type", step.actionType)
                put("depth", step.depth)
                put("iteration", step.iteration)
                put("status", step.status)
                put("duration_ms", step.durationMs)
                LogText.parse(step.errorMessage)?.code?.let { put("error_code", it) }
            }
        })
    }

    private companion object {
        val TERMINAL_PHASES = setOf(RunPhase.SUCCEEDED, RunPhase.FAILED, RunPhase.CANCELLED,
            RunPhase.INTERRUPTED, RunPhase.OUTCOME_UNKNOWN).mapTo(mutableSetOf()) { it.name }
        const val KEEP_RUNS = 32
        const val RETENTION_MS = 7 * 24 * 60 * 60 * 1_000L
    }
}

internal fun isUncertainUiResult(message: String?): Boolean = when (message?.let(LogText::parse)?.code) {
    "ui_tap_outcome_unknown", "ui_node_outcome_unknown" -> true
    else -> false
}
