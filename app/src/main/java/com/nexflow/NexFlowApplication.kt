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
package com.nexflow

import com.nexflow.image.FlowImages
import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.service.ExecutionJournal
import com.nexflow.share.ShareDispatch
import dagger.Lazy
import com.nexflow.prefs.BackupPrefs
import com.nexflow.work.BackupReminderWorker
import com.nexflow.work.LogPrunerWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

@HiltAndroidApp
class NexFlowApplication : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var executionJournal: ExecutionJournal
    @Inject lateinit var flowRepository: Lazy<FlowRepository>
    @Inject lateinit var shareDispatch: ShareDispatch

    private val startup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.create(this)
        LogPrunerWorker.schedule(this)
        BackupReminderWorker.schedule(this, BackupPrefs.reminder(this), keepExisting = true)
        // Here rather than in the engine: sharing works with automation switched off.
        startup.launch {
            try {
                flowRepository.get().observeEnabled().collect(shareDispatch::sync)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("NexFlowApplication", "Could not keep the share target in step", error)
            }
        }
        startup.launch {
            try {
                executionJournal.reconcile()
                // Image templates arrived only through flowpack imports, which no longer exist.
                File(filesDir, "flow_assets").deleteRecursively()
                File(cacheDir, "flow_imports").deleteRecursively()
                FlowImages(this@NexFlowApplication).sweep()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.w("NexFlowApplication", "Local execution data reconciliation failed", error)
            }
        }
    }
}
