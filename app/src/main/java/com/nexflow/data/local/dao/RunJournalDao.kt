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
package com.nexflow.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import com.nexflow.data.local.entity.RunJournalEntity
import com.nexflow.data.local.entity.RunJournalStepEntity

@Dao
interface RunJournalDao {
    @Insert suspend fun insert(run: RunJournalEntity)

    @Insert suspend fun appendStep(step: RunJournalStepEntity)

    @Query("SELECT * FROM run_journal WHERE id = :id")
    suspend fun find(id: String): RunJournalEntity?

    @Query("""
        SELECT EXISTS(SELECT 1 FROM run_journal WHERE id = :id
            AND phase IN ('SUCCEEDED','FAILED','CANCELLED','INTERRUPTED','OUTCOME_UNKNOWN'))
    """)
    fun observeDiagnosticAvailable(id: String): Flow<Boolean>

    @Query("SELECT * FROM run_journal_steps WHERE run_id = :id ORDER BY seq")
    suspend fun steps(id: String): List<RunJournalStepEntity>

    @Query("UPDATE run_journal SET phase = :phase, reason = :reason, updated_at = :now WHERE id = :id")
    suspend fun updatePhase(id: String, phase: String, reason: String?, now: Long)

    @Query("UPDATE run_journal SET current_action_id = :actionId, updated_at = :now WHERE id = :id")
    suspend fun startStep(id: String, actionId: String, now: Long): Int

    @Query("UPDATE run_journal SET current_action_id = NULL WHERE id = :id AND current_action_id = :actionId")
    suspend fun endStep(id: String, actionId: String)

    @Query("UPDATE run_journal SET pending_action_id = :actionId, updated_at = :now WHERE id = :id")
    suspend fun markDispatchIntent(id: String, actionId: String, now: Long): Int

    @Query("UPDATE run_journal SET pending_action_id = NULL WHERE id = :id AND pending_action_id = :actionId")
    suspend fun clearDispatchIntent(id: String, actionId: String)

    @Query("UPDATE run_journal SET pending_action_id = NULL WHERE id = :id")
    suspend fun clearAnyDispatchIntent(id: String)

    @Query("DELETE FROM run_journal_steps WHERE run_id = :id AND seq BETWEEN :first AND :last")
    suspend fun trimMiddle(id: String, first: Int, last: Int)

    @Query("""
        UPDATE run_journal SET
            phase = CASE WHEN pending_action_id IS NULL THEN 'INTERRUPTED' ELSE 'OUTCOME_UNKNOWN' END,
            reason = 'PROCESS_RESTARTED',
            updated_at = :now
        WHERE phase IN ('QUEUED','RUNNING','PAUSING','PAUSED','WAITING_USER')
    """)
    suspend fun reconcile(now: Long)

    @Query("DELETE FROM run_journal WHERE phase IN ('SUCCEEDED','FAILED','CANCELLED','INTERRUPTED','OUTCOME_UNKNOWN')")
    suspend fun deleteFinished()

    @Query("""
        DELETE FROM run_journal WHERE
            phase IN ('SUCCEEDED','FAILED','CANCELLED','INTERRUPTED','OUTCOME_UNKNOWN')
            AND (updated_at < :olderThanMs OR id NOT IN (
                SELECT id FROM run_journal ORDER BY started_at DESC, id DESC LIMIT :keepCount
            ))
    """)
    suspend fun prune(keepCount: Int, olderThanMs: Long)
}
