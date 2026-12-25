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

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.R
import com.nexflow.core.flowschema.BackupCodec
import com.nexflow.core.flowschema.BackupFromNewerApp
import com.nexflow.core.flowschema.BackupTooLarge
import com.nexflow.core.flowschema.BackupWrongPassword
import com.nexflow.data.backup.BackupCandidate
import com.nexflow.data.backup.BackupInspection
import com.nexflow.data.backup.BackupService
import com.nexflow.data.backup.ConflictChoice
import com.nexflow.data.backup.CreatedBackup
import com.nexflow.data.backup.EnableOutcome
import com.nexflow.data.backup.RejectedBackupFlow
import com.nexflow.data.backup.RestoreOutcome
import com.nexflow.prefs.BackupPrefs
import com.nexflow.prefs.BackupReminder
import com.nexflow.prefs.LastBackup
import com.nexflow.work.BackupReminderWorker
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a chosen backup would do, shown before anything is written. */
data class RestoreSummary(
    val createdAtMillis: Long?,
    val newCount: Int,
    val identicalCount: Int,
    val differentCount: Int,
    val rejected: List<RejectedBackupFlow>,
    val secretsIncluded: Boolean,
    /** The device's flows that "replace" would overwrite. */
    val replaceNames: List<String> = emptyList(),
)

sealed interface BackupDialog {
    data object ExportPassword : BackupDialog
    data class RestorePassword(val wrong: Boolean) : BackupDialog
    data class Preview(val summary: RestoreSummary) : BackupDialog
    data class Restored(val outcome: RestoreOutcome) : BackupDialog
    data class Enabled(val outcome: EnableOutcome) : BackupDialog
}

data class BackupUiState(
    val dialog: BackupDialog? = null,
    val busy: Boolean = false,
    val lastBackup: LastBackup? = null,
    val reminder: BackupReminder = BackupReminder.OFF,
)

sealed interface BackupEvent {
    /** Open the system's "save as" screen. */
    data class PickSaveLocation(val fileName: String) : BackupEvent
    data class Saved(val flowCount: Int, val failed: List<String>) : BackupEvent
    data class Failed(@param:StringRes val message: Int) : BackupEvent
}

@HiltViewModel
class BackupViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val backups: BackupService,
) : ViewModel() {

    private val _state = MutableStateFlow(
        BackupUiState(lastBackup = BackupPrefs.lastBackup(context), reminder = BackupPrefs.reminder(context)),
    )
    val state: StateFlow<BackupUiState> = _state.asStateFlow()

    private val eventChannel = Channel<BackupEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    /** Made, and waiting for the user to say where it goes. */
    private var created: CreatedBackup? = null

    /** Chosen for restoring: the file, then what is in it. */
    private var chosen: ByteArray? = null
    private var inspection: BackupInspection? = null

    fun startExport() = work(R.string.backup_export_failed) {
        if (backups.hasFlows()) show(BackupDialog.ExportPassword) else send(R.string.backup_nothing)
    }

    /** An empty [password] means an unencrypted file without the secrets. */
    fun createBackup(password: String) {
        show(null)
        work(R.string.backup_export_failed) {
            created = backups.create(password.takeIf { it.isNotEmpty() }?.toCharArray())
            eventChannel.send(BackupEvent.PickSaveLocation("nexflow-backup-${LocalDate.now()}.nexbackup"))
        }
    }

    /** The "save as" screen came back; [uri] is null when the user backed out. */
    fun saveTo(uri: Uri?) {
        val backup = created
        created = null
        if (uri == null) return
        work(R.string.backup_export_failed) {
            withContext(Dispatchers.IO) {
                // Without the bytes (the process was restarted while the picker was open) the
                // empty file the picker made would look like a backup. Remove it.
                if (backup == null) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    throw IOException("nothing to write")
                }
                val output = context.contentResolver.openOutputStream(uri, "wt")
                    ?: throw IOException("Document is not writable")
                output.use { it.write(backup.bytes) }
            }
            checkNotNull(backup)
            val last = LastBackup(System.currentTimeMillis(), backup.flowCount, backup.fingerprint)
            BackupPrefs.recordBackup(context, last)
            _state.update { it.copy(lastBackup = last) }
            eventChannel.send(BackupEvent.Saved(backup.flowCount, backup.failed))
        }
    }

    fun openBackup(uri: Uri) = work(R.string.backup_restore_failed) {
        val bytes = withContext(Dispatchers.IO) {
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("Document is not readable")
            input.use(BackupCodec::read)
        }
        chosen = bytes
        if (BackupCodec.isEncrypted(bytes)) show(BackupDialog.RestorePassword(wrong = false)) else inspect(bytes, null)
    }

    fun unlock(password: String) {
        val bytes = chosen ?: return
        show(null)
        work(R.string.backup_restore_failed) {
            try {
                inspect(bytes, password.toCharArray())
            } catch (_: BackupWrongPassword) {
                show(BackupDialog.RestorePassword(wrong = true))
            }
        }
    }

    fun restore(choice: ConflictChoice, copyName: (String) -> String) {
        val inspected = inspection ?: return
        show(null)
        work(R.string.backup_restore_failed) {
            val outcome = backups.restore(inspected, choice, copyName)
            forgetChosen()
            show(BackupDialog.Restored(outcome))
        }
    }

    fun enable(ids: List<String>) {
        show(null)
        work(R.string.backup_restore_failed) {
            show(BackupDialog.Enabled(backups.enable(ids)))
        }
    }

    fun dismissDialog() {
        forgetChosen()
        show(null)
    }

    fun setReminder(reminder: BackupReminder) {
        BackupPrefs.setReminder(context, reminder)
        BackupReminderWorker.schedule(context, reminder)
        _state.update { it.copy(reminder = reminder) }
    }

    private suspend fun inspect(bytes: ByteArray, password: CharArray?) {
        val result = backups.inspect(bytes, password)
        inspection = result
        show(
            BackupDialog.Preview(
                RestoreSummary(
                    createdAtMillis = runCatching { Instant.parse(result.document.createdAt).toEpochMilli() }.getOrNull(),
                    newCount = result.count(BackupCandidate.Match.NEW),
                    identicalCount = result.count(BackupCandidate.Match.IDENTICAL),
                    differentCount = result.count(BackupCandidate.Match.DIFFERENT),
                    rejected = result.rejected,
                    secretsIncluded = result.document.secretsIncluded,
                    replaceNames = result.candidates
                        .filter { it.match == BackupCandidate.Match.DIFFERENT }
                        .mapNotNull { it.existingName },
                ),
            ),
        )
    }

    private fun forgetChosen() {
        chosen = null
        inspection = null
    }

    private fun show(dialog: BackupDialog?) = _state.update { it.copy(dialog = dialog) }

    private suspend fun send(@StringRes message: Int) = eventChannel.send(BackupEvent.Failed(message))

    /** Runs [block] with the progress dialog up, and turns any failure into a message. */
    private fun work(@StringRes failure: Int, block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true) }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: BackupTooLarge) {
                send(R.string.backup_too_large)
            } catch (_: BackupFromNewerApp) {
                send(R.string.backup_from_newer_app)
            } catch (_: Exception) {
                // An unreadable file, or storage that refused: nothing more specific to say.
                send(failure)
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
