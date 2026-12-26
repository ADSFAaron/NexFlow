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
package com.nexflow.smoke

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Backing up and restoring by hand: the shrunk build, the real buttons and the system's file screens.
 * What goes into a backup and what comes out is tested in `:app`; this is about getting there.
 *
 * Not part of CI: it depends on the phone's own file screen, which differs by maker and version. Run
 * it with `tools/run-smoke.sh <app> <test> com.nexflow.smoke.BackupSmokeTest` before a release that
 * touched backups. All passwords and values are made up.
 */
@LargeTest
@RunWith(AndroidJUnit4::class)
class BackupSmokeTest {

    private val app = AppUnderTest()
    private val files = SystemFiles()

    @After
    fun removeOurFiles() = files.cleanUp()

    @Test
    fun aPasswordBackupBringsBackWhatClearingTheAppLost() = app.journey {
        app.firstRun()
        createTwoFlows()
        createGlobal()
        val backup = files.newName()
        backUp(PASSWORD) { files.save(backup) }
        app.find(app.text(app.plural(R.plurals.backup_saved, 2)))
        assertNotNull("$backup is not in Downloads", files.size(backup))

        app.reset()
        app.firstRun()
        app.assertFlows(emptyMap())

        // A wrong password changes nothing, whether the user gives up or tries again.
        openBackup(backup)
        unlock(WRONG_PASSWORD)
        app.find(app.text(R.string.backup_wrong_password))
        app.tap(app.text(R.string.action_cancel))
        app.assertFlows(emptyMap())
        openBackup(backup)
        unlock(WRONG_PASSWORD)
        app.find(app.text(R.string.backup_wrong_password))
        unlock(PASSWORD)

        app.find(app.text(app.plural(R.plurals.backup_new_count, 2)))
        app.tap(app.text(R.string.backup_restore_action))
        app.find(app.text(app.plural(R.plurals.backup_restored_count, 2)))
        app.find(app.text(app.plural(R.plurals.backup_were_enabled, 1)))
        app.tap(app.text(R.string.backup_not_now))
        app.assertFlows(mapOf(ON to false, OFF to false))
        assertGlobal()

        app.assertFlows(mapOf(ON to false, OFF to false))
        app.tap(app.flowSwitch(ON))
        app.find(app.flowSwitch(ON).checked(true))
        app.openFlow(ON)
        app.runFlow()
        app.assertLoggedAsSuccess(ON)

        // The same file once more: everything is already here.
        openBackup(backup)
        unlock(PASSWORD)
        app.find(app.text(app.plural(R.plurals.backup_identical_count, 2)))
        app.tap(app.text(R.string.backup_restore_action))
        app.find(app.text(app.plural(R.plurals.backup_skipped_count, 2)))
        app.tap(app.text(R.string.action_ok))
        app.assertFlows(mapOf(ON to true, OFF to false))
    }

    @Test
    fun aBackupWithoutAPasswordCanTurnTheFlowBackOn() = app.journey {
        app.firstRun()
        createTwoFlows()
        val backup = files.newName()
        backUp(password = null) { files.save(backup) }
        app.find(app.text(app.plural(R.plurals.backup_saved, 2)))

        app.reset()
        app.firstRun()
        openBackup(backup)
        app.find(app.text(R.string.backup_no_secrets))
        app.tap(app.text(R.string.backup_restore_action))
        app.tap(app.text(app.plural(R.plurals.backup_enable, 1)))
        app.find(app.text(app.plural(R.plurals.backup_enabled_count, 1)))
        app.tap(app.text(R.string.action_ok))
        app.assertFlows(mapOf(ON to true, OFF to false))
    }

    @Test
    fun backingOutOfTheSaveScreenIsNotABackup() = app.journey {
        app.firstRun()
        createTwoFlows()
        backUp(PASSWORD) { files.leaveSaveScreen() }
        app.find(app.text(R.string.backup_export))
        app.find(app.text(R.string.backup_never))
    }

    @Test
    fun filesThatAreNotWholeBackupsChangeNothing() = app.journey {
        app.firstRun()
        createTwoFlows()
        val plain = files.newName()
        backUp(password = null) { files.save(plain) }
        app.find(app.text(app.plural(R.plurals.backup_saved, 2)))
        val encrypted = files.newName()
        backUp(PASSWORD) { files.save(encrypted) }
        app.find(app.text(app.plural(R.plurals.backup_saved, 2)))
        val before = mapOf(ON to true, OFF to false)

        for (broken in listOf(files.unrelated(), files.truncated(plain, 300))) {
            openBackup(broken)
            app.find(app.text(R.string.backup_restore_failed))
            app.assertFlows(before)
        }

        // Encrypted bytes that do not check out look the same whether the password or the file is wrong.
        openBackup(files.truncated(encrypted, 300))
        unlock(PASSWORD)
        app.find(app.text(R.string.backup_wrong_password))
        app.tap(app.text(R.string.action_cancel))
        app.assertFlows(before)
    }

    /** The backup is only in memory until it has a file, so losing the process loses it. */
    @Test
    fun losingTheProcessWhileSavingLeavesNoEmptyBackup() = app.journey {
        app.firstRun()
        createTwoFlows()
        // The engine's foreground service would keep the process alive.
        app.tap(app.described(R.string.flows_stop_service))
        app.find(app.described(R.string.flows_start_service))
        val backup = files.newName()
        backUp(PASSWORD) {
            files.waitForSaveScreen()
            app.killInBackground()
            files.save(backup)
        }
        app.find(app.text(R.string.backup_export_failed))
        app.waitForIdle()
        assertNull("An empty $backup was left behind", files.size(backup))
        app.find(app.text(R.string.backup_never))
    }

    /** [ON] is enabled, as new flows are, and [OFF] is not. Ends on the flow list. */
    private fun createTwoFlows() {
        for (name in listOf(ON, OFF)) {
            app.createFlow(name)
            app.leavePage()
        }
        app.tap(app.flowSwitch(OFF))
        app.find(app.flowSwitch(OFF).checked(false))
        app.assertFlows(mapOf(ON to true, OFF to false))
    }

    private fun createGlobal() {
        openSetting(R.string.settings_global_variables)
        app.find(app.described(R.string.action_back))
        app.find(app.text(R.string.gv_empty))
        // "Add variable" has no label for accessibility, but on the empty page nothing else can be tapped.
        app.findAll(app.clickable()).single { !it.hasObject(app.described(R.string.action_back)) }.click()
        app.find(app.text(R.string.gv_new))
        app.findAll(app.inputs()).first().text = GLOBAL
        app.findAll(app.inputs()).last().text = VALUE
        app.tap(app.text(R.string.action_save).enabled(true))
        app.find(app.text("{{g:$GLOBAL}}"))
        app.leavePage()
    }

    private fun assertGlobal() {
        openSetting(R.string.settings_global_variables)
        app.find(app.text("{{g:$GLOBAL}}"))
        app.find(app.text(app.string(R.string.gv_row_values, VALUE, VALUE)))
        app.leavePage()
    }

    /** Up to the system's "save as" screen, where [onSaveScreen] takes over. */
    private fun backUp(password: String?, onSaveScreen: () -> Unit) {
        openSetting(R.string.backup_export)
        app.find(app.text(R.string.backup_password_optional))
        if (password != null) {
            app.find(app.inputs()).text = password
            app.find(app.text(R.string.backup_password_repeat))
            app.findAll(app.inputs()).last().text = password
        }
        app.tap(app.text(R.string.backup_export_action).enabled(true))
        onSaveScreen()
    }

    private fun openBackup(name: String) {
        openSetting(R.string.backup_restore)
        files.open(name)
    }

    private fun unlock(password: String) {
        app.find(app.text(R.string.backup_password))
        app.find(app.inputs()).text = password
        app.tap(app.text(R.string.action_ok).enabled(true))
    }

    /** From any tab to the settings row called [title]. */
    private fun openSetting(title: Int) {
        app.goTo(R.string.nav_settings)
        app.scrollTo(app.text(title))
        app.tap(app.text(title))
    }

    private companion object {
        const val PASSWORD = "fake-password-1"
        const val WRONG_PASSWORD = "fake-password-2"
        const val ON = "Backup flow on"
        const val OFF = "Backup flow off"
        const val GLOBAL = "backup_global"
        const val VALUE = "fake-value"
    }
}
