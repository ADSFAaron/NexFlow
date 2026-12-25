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
package com.nexflow.prefs

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** How often to remind the user to back up. [days] is null when they asked not to be. */
enum class BackupReminder(val days: Int?) { OFF(null), WEEKLY(7), MONTHLY(30) }

/** The last full backup made on this device. */
data class LastBackup(val atMillis: Long, val flowCount: Int, val fingerprint: String)

object BackupPrefs {
    private const val PREFS_NAME = "nexflow_settings"
    private const val KEY_AT = "backup_last_at"
    private const val KEY_COUNT = "backup_last_count"
    private const val KEY_FINGERPRINT = "backup_last_fingerprint"
    private const val KEY_REMINDER = "backup_reminder"
    private const val KEY_HINT_DISMISSED = "backup_hint_dismissed"

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun lastBackup(context: Context): LastBackup? {
        val prefs = prefs(context)
        val at = prefs.getLong(KEY_AT, 0)
        if (at == 0L) return null
        return LastBackup(at, prefs.getInt(KEY_COUNT, 0), prefs.getString(KEY_FINGERPRINT, "").orEmpty())
    }

    fun recordBackup(context: Context, backup: LastBackup) {
        prefs(context).edit {
            putLong(KEY_AT, backup.atMillis)
            putInt(KEY_COUNT, backup.flowCount)
            putString(KEY_FINGERPRINT, backup.fingerprint)
        }
    }

    fun reminder(context: Context): BackupReminder {
        val name = prefs(context).getString(KEY_REMINDER, null)
        return BackupReminder.entries.firstOrNull { it.name == name } ?: BackupReminder.OFF
    }

    fun setReminder(context: Context, reminder: BackupReminder) {
        prefs(context).edit { putString(KEY_REMINDER, reminder.name) }
    }

    fun hintDismissed(context: Context): Boolean = prefs(context).getBoolean(KEY_HINT_DISMISSED, false)

    fun dismissHint(context: Context) {
        prefs(context).edit { putBoolean(KEY_HINT_DISMISSED, true) }
    }
}
