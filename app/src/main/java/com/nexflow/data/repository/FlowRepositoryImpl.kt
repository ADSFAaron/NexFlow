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
package com.nexflow.data.repository

import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.ExecutionLog
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.ExecutionStep
import com.nexflow.core.automation.model.Flow as AutomationFlow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ConditionJson
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.data.FlowAssetStore
import com.nexflow.data.storesRecordedFlows
import com.nexflow.data.toActionJson
import com.nexflow.data.toDomainAction
import com.nexflow.data.toVariableJson
import com.nexflow.data.local.dao.ExecutionLogDao
import com.nexflow.data.local.dao.ExecutionStepDao
import com.nexflow.data.local.dao.FlowDao
import com.nexflow.data.local.entity.ExecutionLogEntity
import com.nexflow.data.local.entity.ExecutionStepEntity
import com.nexflow.data.local.entity.FlowEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import android.database.sqlite.SQLiteConstraintException
import android.util.Log
import androidx.room.withTransaction
import com.nexflow.data.local.NexFlowDatabase

class FlowRepositoryImpl internal constructor(
    private val db: NexFlowDatabase,
    private val flowDao: FlowDao,
    private val logDao: ExecutionLogDao,
    private val stepDao: ExecutionStepDao,
    private val formatVersion: Int,
    private val includeV2Drafts: Boolean = false,
    private val assetStore: FlowAssetStore? = null,
) : FlowRepository {
    @Inject constructor(
        db: NexFlowDatabase,
        flowDao: FlowDao,
        logDao: ExecutionLogDao,
        stepDao: ExecutionStepDao,
        assetStore: FlowAssetStore,
    ) : this(db, flowDao, logDao, stepDao, FlowSerializer.CURRENT_SCHEMA_VERSION, storesRecordedFlows, assetStore)

    internal constructor(db: NexFlowDatabase, flowDao: FlowDao, logDao: ExecutionLogDao, stepDao: ExecutionStepDao) :
        this(db, flowDao, logDao, stepDao, FlowSerializer.CURRENT_SCHEMA_VERSION, storesRecordedFlows)

    private val json = Json

    override fun observeAll(): Flow<List<AutomationFlow>> =
        flowDao.observeAll().map { list -> list.mapNotNull { it.readFlow() } }

    override fun observeEnabled(): Flow<List<AutomationFlow>> =
        flowDao.observeEnabled().map { list -> list.mapNotNull { it.readFlow() } }

    override suspend fun getById(id: String): AutomationFlow? =
        flowDao.getById(id)?.readFlow()

    override suspend fun save(flow: AutomationFlow) {
        saveWithAssets(flow) { flowDao.upsert(it) }
    }

    override suspend fun updateExisting(id: String, transform: (AutomationFlow) -> AutomationFlow): Boolean =
        db.withTransaction {
            val current = getById(id) ?: return@withTransaction false
            save(transform(current))
            true
        }

    override suspend fun insertIfAbsent(flow: AutomationFlow): Boolean =
        saveWithAssets(flow) { flowDao.insertIfAbsent(it) != -1L }

    private suspend fun <T> saveWithAssets(flow: AutomationFlow, save: suspend (FlowEntity) -> T): T {
        val entity = flow.toEntity()
        val assets = flow.metadata?.assets.orEmpty()
        if (assetStore == null || assets.isEmpty()) return save(entity)
        return db.withTransaction {
            assetStore.requireAvailable(assets)
            save(entity)
        }
    }

    override suspend fun delete(id: String) {
        assetStore?.reconcile()
        flowDao.deleteById(id)
    }

    override suspend fun updateTriggers(id: String, triggers: List<Trigger>) {
        flowDao.setTriggers(id, json.encodeToString(triggers.map { it.toJson() }))
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        flowDao.setEnabled(id, enabled)
    }

    override suspend fun saveExecutionLog(log: ExecutionLog, steps: List<ExecutionStep>) {
        try {
            // One transaction, so deleting the flow cannot land between the two inserts: the
            // delete cascades to this log, and the steps that follow then point at nothing.
            db.withTransaction {
                // Parent first: the steps carry a foreign key to it, so the reverse order fails.
                logDao.insert(log.toEntity())
                if (steps.isNotEmpty()) stepDao.insertAll(steps.map { it.toEntity() })
            }
        } catch (e: SQLiteConstraintException) {
            // The flow was deleted while this run was finishing — the user deleting a flow the
            // moment it ran. There is nothing left to attach the log to, and the exception,
            // uncaught in the engine's coroutine, used to take the whole app down with it.
            Log.w(TAG, "Dropped the log of a run whose flow was deleted", e)
        }
    }

    override fun observeLogsForFlow(flowId: String): Flow<List<ExecutionLog>> =
        logDao.observeByFlowId(flowId).map { list -> list.map { it.toDomain() } }

    override fun observeRecentLogs(limit: Int): Flow<List<ExecutionLog>> =
        logDao.observeRecent(limit).map { list -> list.map { it.toDomain() } }

    override fun observeLog(logId: String): Flow<ExecutionLog?> =
        logDao.observeById(logId).map { it?.toDomain() }

    override fun observeStepsForLog(logId: String): Flow<List<ExecutionStep>> =
        stepDao.observeForLog(logId).map { list -> list.map { it.toDomain() } }

    override suspend fun deleteOldLogs(keepCount: Int, olderThanMs: Long) {
        logDao.trimToCount(keepCount)
        logDao.deleteOlderThan(olderThanMs)
    }

    override suspend fun deleteAllLogs() {
        db.withTransaction {
            logDao.deleteAll()
            db.runJournalDao().deleteFinished()
        }
    }

    // --- Entity → Domain ---

    private fun FlowEntity.readFlow(): AutomationFlow? = try {
        require(supportsFormat(schemaVersion)) { "Unsupported Flow schema" }
        toDomain().also { it.requireFormat() }
    } catch (error: IllegalArgumentException) {
        // A malformed row must never subscribe a trigger or lose a condition while decoding.
        // Keep the row intact. Omitting this one flow leaves the other subscriptions running.
        Log.w(TAG, "Cannot load Flow $id (${error.javaClass.simpleName})")
        null
    }

    private fun FlowEntity.toDomain(): AutomationFlow = AutomationFlow(
        id = id,
        schemaVersion = schemaVersion,
        name = name,
        description = description,
        author = author,
        icon = icon,
        iconColor = iconColor,
        tags = runCatching { json.decodeFromString<List<String>>(tags) }.getOrDefault(emptyList()),
        enabled = enabled,
        createdAt = createdAt,
        updatedAt = updatedAt,
        triggers = json.decodeFromString<List<TriggerJson>>(triggers).map { it.toDomain() },
        triggerLogic = TriggerLogic.valueOf(triggerLogic),
        conditions = json.decodeFromString<List<ConditionJson>>(conditions).map { it.toDomain() },
        actions = json.decodeFromString<List<ActionJson>>(actions).map(ActionJson::toDomainAction),
        variables = json.decodeFromString<List<VariableJson>>(variables).map { it.toDomain() },
        metadata = metadataJson?.let { json.decodeFromString<FlowMetadata>(it) },
    )

    private fun TriggerJson.toDomain() = Trigger(
        id = id,
        type = TriggerType.valueOf(type),
        configJson = config,
    )

    private fun ConditionJson.toDomain() = Condition(
        id = id,
        // Kept as stored: an unmapped type (MacroDroid's "UNKNOWN") must still load so the user can
        // see, edit or delete the flow. ConditionGate refuses to run it with cond_unknown_type.
        type = type,
        configJson = config,
        negate = negate,
    )

    private fun VariableJson.toDomain() = Variable(
        name = name,
        type = VariableType.valueOf(type),
        defaultValue = defaultValue.jsonPrimitive.contentOrNull ?: defaultValue.toString(),
        askOnRun = askOnRun,
        prompt = prompt,
    )

    private fun ExecutionLogEntity.toDomain() = ExecutionLog(
        id = id,
        flowId = flowId,
        triggeredAt = triggeredAt,
        status = runCatching { ExecutionStatus.valueOf(status) }.getOrDefault(ExecutionStatus.FAIL),
        errorMessage = errorMessage,
        executionDurationMs = executionDurationMs,
    )

    private fun ExecutionStepEntity.toDomain() = ExecutionStep(
        logId = logId,
        seq = seq,
        actionId = actionId,
        // A row whose type this build no longer knows is history, not a crash: fall back to a
        // harmless type so the rest of the run's log still renders.
        actionType = runCatching { ActionType.valueOf(actionType) }.getOrDefault(ActionType.TOAST),
        depth = depth,
        iteration = iteration,
        status = runCatching { ExecutionStatus.valueOf(status) }.getOrDefault(ExecutionStatus.FAIL),
        errorMessage = errorMessage,
        note = note,
        resolvedConfig = resolvedConfig,
        durationMs = durationMs,
    )

    // --- Domain → Entity ---

    private fun ExecutionStep.toEntity() = ExecutionStepEntity(
        logId = logId,
        seq = seq,
        actionId = actionId,
        actionType = actionType.name,
        depth = depth,
        iteration = iteration,
        status = status.name,
        errorMessage = errorMessage,
        note = note,
        resolvedConfig = resolvedConfig,
        durationMs = durationMs,
    )

    private fun supportsFormat(version: Int): Boolean =
        version == formatVersion || (includeV2Drafts && version == 2)

    private fun AutomationFlow.requireFormat() {
        require(supportsFormat(schemaVersion)) { "Unsupported Flow schema" }
        require((metadata != null) == (schemaVersion == 2)) { "Flow metadata does not match its schema" }
        if (schemaVersion == 1) {
            require(actions.none { it.policy != null || it.origin != null || V2Actions.contains(it.type.name) }) {
                "Flow actions do not match schema 1"
            }
        }
    }

    private fun AutomationFlow.toEntity(): FlowEntity {
        requireFormat()
        return FlowEntity(
            id = id,
            schemaVersion = schemaVersion,
            name = name,
            description = description,
            author = author,
            icon = icon,
            iconColor = iconColor,
            tags = json.encodeToString(tags),
            enabled = enabled,
            createdAt = createdAt,
            updatedAt = updatedAt,
            triggers = json.encodeToString(triggers.map { it.toJson() }),
            triggerLogic = triggerLogic.name,
            conditions = json.encodeToString(conditions.map { it.toJson() }),
            actions = json.encodeToString(actions.map { it.toActionJson() }),
            variables = json.encodeToString(variables.map { it.toVariableJson(schemaVersion) }),
            metadataJson = metadata?.let { json.encodeToString(it) },
        )
    }

    private fun Trigger.toJson() = TriggerJson(
        id = id,
        type = type.name,
        config = configJson,
    )

    private fun Condition.toJson() = ConditionJson(
        id = id,
        type = type,
        config = configJson,
        negate = negate,
    )

    private fun ExecutionLog.toEntity() = ExecutionLogEntity(
        id = id,
        flowId = flowId,
        triggeredAt = triggeredAt,
        status = status.name,
        errorMessage = errorMessage,
        executionDurationMs = executionDurationMs,
    )

    private companion object {
        const val TAG = "FlowRepository"
    }
}
