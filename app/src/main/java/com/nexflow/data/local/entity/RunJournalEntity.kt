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
package com.nexflow.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "run_journal",
    foreignKeys = [ForeignKey(
        entity = FlowEntity::class,
        parentColumns = ["id"],
        childColumns = ["flow_id"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("flow_id"), Index("started_at")],
)
data class RunJournalEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "flow_id") val flowId: String,
    @ColumnInfo(name = "flow_revision") val flowRevision: String,
    @ColumnInfo(name = "flow_json") val flowJson: String,
    @ColumnInfo(name = "trigger_reason") val triggerReason: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    val phase: String,
    val reason: String? = null,
    @ColumnInfo(name = "current_action_id") val currentActionId: String? = null,
    @ColumnInfo(name = "pending_action_id") val pendingActionId: String? = null,
)

@Entity(
    tableName = "run_journal_steps",
    primaryKeys = ["run_id", "seq"],
    foreignKeys = [ForeignKey(
        entity = RunJournalEntity::class,
        parentColumns = ["id"],
        childColumns = ["run_id"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class RunJournalStepEntity(
    @ColumnInfo(name = "run_id") val runId: String,
    val seq: Int,
    @ColumnInfo(name = "action_id") val actionId: String,
    @ColumnInfo(name = "action_type") val actionType: String,
    val depth: Int,
    val iteration: Int,
    val status: String,
    val note: String?,
    @ColumnInfo(name = "error_message") val errorMessage: String?,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
)
