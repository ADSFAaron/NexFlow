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
package com.nexflow.data.local

import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.RoomDatabase
import com.nexflow.data.local.dao.AiConversationDao
import com.nexflow.data.local.dao.ExecutionLogDao
import com.nexflow.data.local.dao.ExecutionStepDao
import com.nexflow.data.local.dao.FlowDao
import com.nexflow.data.local.dao.RunJournalDao
import com.nexflow.data.local.dao.GlobalVariableDao
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.dao.VariableDao
import com.nexflow.data.local.entity.AiConversationEntity
import com.nexflow.data.local.entity.ExecutionLogEntity
import com.nexflow.data.local.entity.ExecutionStepEntity
import com.nexflow.data.local.entity.FlowEntity
import com.nexflow.data.local.entity.GlobalVariableEntity
import com.nexflow.data.local.entity.RunJournalEntity
import com.nexflow.data.local.entity.RunJournalStepEntity
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.local.entity.VariableEntity

@Database(
    entities = [
        FlowEntity::class,
        ExecutionLogEntity::class,
        ExecutionStepEntity::class,
        VariableEntity::class,
        GlobalVariableEntity::class,
        AiConversationEntity::class,
        RunJournalEntity::class,
        RunJournalStepEntity::class,
        StoreInstallEntity::class,
    ],
    version = 11,
    exportSchema = true,
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        // v3 adds the global_variables table; a pure table addition is auto-migratable.
        AutoMigration(from = 2, to = 3),
        // v4 adds ai_conversations, likewise a pure table addition.
        AutoMigration(from = 3, to = 4),
        // v5 adds execution_steps — a new table, foreign key included, so still auto-migratable.
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        // v8 adds store_installs (Flow Store P3): a new table, so still auto-migratable.
        AutoMigration(from = 7, to = 8),
        // v9 adds store_installs.setup_targets and revoked_reason (Flow Store P4): new columns,
        // one with a default and one nullable.
        AutoMigration(from = 8, to = 9),
        // 9 to 10 changes no table, only what is in them: see [LegacyFlowMigration].
        // 10 to 11 likewise: see [RetiredFieldMigration].
    ],
)
abstract class NexFlowDatabase : RoomDatabase() {
    abstract fun flowDao(): FlowDao
    abstract fun runJournalDao(): RunJournalDao
    abstract fun executionLogDao(): ExecutionLogDao
    abstract fun executionStepDao(): ExecutionStepDao
    abstract fun variableDao(): VariableDao
    abstract fun globalVariableDao(): GlobalVariableDao
    abstract fun aiConversationDao(): AiConversationDao
    abstract fun storeInstallDao(): StoreInstallDao
}
