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
package com.nexflow.di

import android.content.Context
import androidx.room.Room
import com.nexflow.data.local.LegacyFlowMigration
import com.nexflow.data.local.RetiredFieldMigration
import com.nexflow.executor.VolumeActionExecutor
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.local.dao.ExecutionLogDao
import com.nexflow.data.local.dao.ExecutionStepDao
import com.nexflow.data.local.dao.FlowDao
import com.nexflow.data.local.dao.AiConversationDao
import com.nexflow.data.local.dao.GlobalVariableDao
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.dao.VariableDao
import com.nexflow.prefs.UpgradeNoticePrefs
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): NexFlowDatabase =
        Room.databaseBuilder(
            context,
            NexFlowDatabase::class.java,
            "nexflow.db",
        ).addMigrations(
            LegacyFlowMigration { UpgradeNoticePrefs.set(context, it) },
            RetiredFieldMigration { stream -> VolumeActionExecutor.maxVolume(context, stream) },
        ).build()

    @Provides
    fun provideFlowDao(db: NexFlowDatabase): FlowDao = db.flowDao()

    @Provides
    fun provideExecutionLogDao(db: NexFlowDatabase): ExecutionLogDao = db.executionLogDao()

    @Provides
    fun provideExecutionStepDao(db: NexFlowDatabase): ExecutionStepDao = db.executionStepDao()

    @Provides
    fun provideVariableDao(db: NexFlowDatabase): VariableDao = db.variableDao()

    @Provides
    fun provideGlobalVariableDao(db: NexFlowDatabase): GlobalVariableDao = db.globalVariableDao()

    @Provides
    fun provideAiConversationDao(db: NexFlowDatabase): AiConversationDao = db.aiConversationDao()

    @Provides
    fun provideStoreInstallDao(db: NexFlowDatabase): StoreInstallDao = db.storeInstallDao()
}
