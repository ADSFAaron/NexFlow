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
package com.nexflow.ui.settings

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.backup.BackupService
import com.nexflow.data.backup.ConflictChoice
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.store.FlowSecrets
import com.nexflow.data.store.StoreCleanup
import com.nexflow.data.store.StoreSecrets
import com.nexflow.data.toFlowJson
import com.nexflow.permissions.FlowPermissionChecker
import com.nexflow.prefs.BackupPrefs
import com.nexflow.prefs.BackupReminder
import com.nexflow.trigger.TimeTriggerScheduler
import com.nexflow.work.BackupReminderWorker
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class BackupViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
    private val flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
    private val globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
    private val installs = db.storeInstallDao()
    private val service = BackupService(
        context, flows, globals, installs,
        FlowSecrets(StoreSecrets(installs)),
        FlowPermissionChecker(context, TimeTriggerScheduler(context)),
        StoreCleanup(flows, globals, installs),
    )
    private val file = File(context.cacheDir, "test.nexbackup")
    private lateinit var vm: BackupViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        vm = BackupViewModel(context, service)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        db.close()
    }

    private fun add(id: String = FLOW_ID) = runBlocking {
        val draft = Flow(
            id = id, schemaVersion = 2, name = "Report home", description = "", author = "", tags = emptyList(),
            enabled = false, createdAt = 1, updatedAt = 1,
            triggers = listOf(Trigger(id = "t1", type = TriggerType.MANUAL, config = emptyMap())),
            triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = emptyList(), variables = emptyList(),
        )
        val requirements = FlowCatalog.bundled.requirementsFor(draft.toFlowJson())
        flows.save(draft.copy(metadata = FlowMetadata(requirements, FlowExecution())))
    }

    private fun nextEvent() = runBlocking { withTimeout(10_000) { vm.events.first() } }

    private fun settled() = runBlocking { withTimeout(10_000) { vm.state.first { !it.busy } } }

    private fun export(password: String) {
        vm.createBackup(password)
        nextEvent()
        settled()
        vm.saveTo(Uri.fromFile(file))
        nextEvent()
        settled()
    }

    @Test
    fun `with nothing to back up no dialog opens`() {
        vm.startExport()

        assertEquals(BackupEvent.Failed(R.string.backup_nothing), nextEvent())
        assertNull(settled().dialog)
    }

    @Test
    fun `saving records when the backup was made`() {
        add()
        vm.startExport()
        assertEquals(BackupDialog.ExportPassword, settled().dialog)

        export("")

        val last = BackupPrefs.lastBackup(context)
        assertNotNull(last)
        assertEquals(1, last!!.flowCount)
        assertEquals(last, vm.state.value.lastBackup)
    }

    @Test
    fun `backing out of the save screen records nothing`() {
        add()
        vm.createBackup("")
        nextEvent()
        settled()

        vm.saveTo(null)

        assertNull(BackupPrefs.lastBackup(context))
    }

    @Test
    fun `a wrong password asks again, the right one shows what is in the file`() {
        add()
        export("long enough")
        runBlocking { db.flowDao().deleteById(FLOW_ID) }

        vm.openBackup(Uri.fromFile(file))
        assertEquals(BackupDialog.RestorePassword(wrong = false), settled().dialog)
        vm.unlock("not the password")
        assertEquals(BackupDialog.RestorePassword(wrong = true), settled().dialog)
        vm.unlock("long enough")
        val preview = settled().dialog as BackupDialog.Preview
        assertEquals(1, preview.summary.newCount)

        vm.restore(ConflictChoice.KEEP_BOTH) { it }
        assertEquals(1, (settled().dialog as BackupDialog.Restored).outcome.restored)
    }

    @Test
    fun `a file that is not a backup is reported`() {
        file.writeText("hello")

        vm.openBackup(Uri.fromFile(file))

        assertEquals(BackupEvent.Failed(R.string.backup_restore_failed), nextEvent())
        assertNull(settled().dialog)
    }

    @Test
    fun `the reminder is scheduled and cancelled with the setting`() {
        fun scheduled() = WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork("nexflow_backup_reminder").get()
            .count { it.state == WorkInfo.State.ENQUEUED }

        vm.setReminder(BackupReminder.WEEKLY)
        assertEquals(1, scheduled())
        assertEquals(BackupReminder.WEEKLY, BackupPrefs.reminder(context))

        vm.setReminder(BackupReminder.OFF)
        assertEquals(0, scheduled())
    }

    @Test
    fun `the reminder speaks only when something changed since the last backup`() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val notifications = shadowOf(context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
        BackupPrefs.setReminder(context, BackupReminder.WEEKLY)
        fun runReminder() = runBlocking {
            TestListenableWorkerBuilder<BackupReminderWorker>(context)
                .setWorkerFactory(
                    object : WorkerFactory() {
                        override fun createWorker(
                            appContext: Context,
                            workerClassName: String,
                            workerParameters: WorkerParameters,
                        ): ListenableWorker = BackupReminderWorker(appContext, workerParameters, service)
                    },
                )
                .build()
                .doWork()
        }

        runReminder()
        assertEquals("no flows", 0, notifications.size())

        add()
        export("")
        runReminder()
        assertEquals("unchanged", 0, notifications.size())

        add(id = "22222222-2222-4222-8222-222222222222")
        runReminder()
        assertEquals("changed", 1, notifications.size())
    }

    private companion object {
        const val FLOW_ID = "11111111-1111-4111-8111-111111111111"
    }
}
