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
package com.nexflow.work

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nexflow.MainActivity
import com.nexflow.R
import com.nexflow.data.backup.BackupService
import com.nexflow.prefs.BackupPrefs
import com.nexflow.prefs.BackupReminder
import com.nexflow.service.RateLimitNotifier
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * The optional "back up again" reminder. It says nothing while the flows are the ones in the last
 * backup: a reminder about a file that is already up to date only teaches people to ignore it.
 */
@HiltWorker
class BackupReminderWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val backups: BackupService,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (BackupPrefs.reminder(applicationContext) == BackupReminder.OFF) return Result.success()
        if (!backups.hasFlows()) return Result.success()
        val last = BackupPrefs.lastBackup(applicationContext)
        if (last?.fingerprint == backups.currentFingerprint()) return Result.success()
        notifyUser(applicationContext)
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "nexflow_backup_reminder"
        private const val NOTIFICATION_TAG = "backup_reminder"

        /** Extra on the launch intent: open the export dialog. */
        const val EXTRA_EXPORT_BACKUP = "com.nexflow.extra.EXPORT_BACKUP"

        /**
         * Starts, moves or stops the reminder to match [reminder]. The first one is a period away.
         * [keepExisting] is for app start: the setting can arrive with a restore of the app's
         * preferences while the scheduled work does not, and an existing timer must not restart.
         */
        fun schedule(context: Context, reminder: BackupReminder, keepExisting: Boolean = false) {
            val work = WorkManager.getInstance(context)
            val days = reminder.days?.toLong()
            if (days == null) {
                work.cancelUniqueWork(WORK_NAME)
                return
            }
            val request = PeriodicWorkRequestBuilder<BackupReminderWorker>(days, TimeUnit.DAYS)
                .setInitialDelay(days, TimeUnit.DAYS)
                .build()
            val policy = if (keepExisting) {
                ExistingPeriodicWorkPolicy.KEEP
            } else {
                ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE
            }
            work.enqueueUniquePeriodicWork(WORK_NAME, policy, request)
        }

        private fun notifyUser(context: Context) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val tap = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java)
                    .putExtra(EXTRA_EXPORT_BACKUP, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val text = context.getString(R.string.backup_reminder_text)
            val notification = NotificationCompat.Builder(context, RateLimitNotifier.CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(context.getString(R.string.backup_reminder_title))
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(tap)
                .setAutoCancel(true)
                .build()
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_TAG, 0, notification)
        }
    }
}
