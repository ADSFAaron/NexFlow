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
import android.content.res.Configuration
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.data.backup.ConflictChoice
import com.nexflow.core.automation.model.ActionType
import com.nexflow.data.backup.EnableCandidate
import com.nexflow.data.backup.FlowRisk
import com.nexflow.data.backup.RejectReason
import com.nexflow.data.backup.RejectedBackupFlow
import com.nexflow.data.backup.RestoreOutcome
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupDialogsTest {
    @get:Rule
    val rule = createComposeRule()

    private val calls = mutableListOf<Any>()

    private fun show(dialog: BackupDialog) {
        rule.setContent {
            BackupDialogs(
                state = BackupUiState(dialog = dialog),
                actions = BackupDialogActions(
                    dismiss = { calls += "dismiss" },
                    createBackup = { calls += "create:$it" },
                    unlock = { calls += "unlock:$it" },
                    restore = { calls += it },
                    enable = { calls.add(it) },
                ),
            )
        }
    }

    @Test
    fun `a password has to be long enough and typed twice`() {
        show(BackupDialog.ExportPassword)
        val button = rule.onNodeWithText("Back up")
        button.assertIsEnabled()

        rule.onAllNodes(hasSetTextAction())[0].performTextInput("short")
        button.assertIsNotEnabled()

        rule.onAllNodes(hasSetTextAction())[0].performTextInput(" but longer")
        button.assertIsNotEnabled()

        rule.onAllNodes(hasSetTextAction())[1].performTextInput("short but longer")
        button.assertIsEnabled()
        button.performClick()
        assertEquals(listOf<Any>("create:short but longer"), calls)
    }

    /** Spelled out here: every other test looks the text up, and would follow it back to "wrong password". */
    @Test
    fun `a backup that will not open may be damaged, and says so in every language`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val damaged = mapOf("en" to "file is damaged", "zh-TW" to "檔案已損壞", "zh-CN" to "文件已损坏", "ja" to "ファイルが破損")
        for ((language, words) in damaged) {
            val configuration = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
            val text = context.createConfigurationContext(configuration).getString(R.string.backup_wrong_password)
            assertTrue("$language: $text", words in text)
        }

        show(BackupDialog.RestorePassword(wrong = true))
        rule.onNodeWithText("file is damaged", substring = true).assertExists()
    }

    @Test
    fun `a flow that differs is kept by default, and replaced only when chosen`() {
        show(BackupDialog.Preview(summary(different = 1)))

        rule.onNodeWithText("Restore").performClick()
        rule.onNodeWithText("Replace with", substring = true).performClick()
        rule.onNodeWithText("Restore").performClick()

        assertEquals(listOf<Any>(ConflictChoice.KEEP_BOTH, ConflictChoice.REPLACE), calls)
    }

    @Test
    fun `a backup with nothing usable cannot be restored`() {
        show(BackupDialog.Preview(summary()))

        rule.onNodeWithText("Restore").assertIsNotEnabled()
    }

    @Test
    fun `flows that were on are only switched on when asked`() {
        show(restored())

        rule.onNodeWithText("Turn on 2 flows").performClick()

        assertEquals(listOf<Any>(listOf("a", "b")), calls)
    }

    @Test
    fun `each flow says what it sends and can be left off`() {
        show(restored())
        rule.onNodeWithText("0912345678", substring = true).assertExists()

        rule.onNodeWithText("Forward SMS").performClick()
        rule.onNodeWithText("Turn on 1 flow").performClick()

        assertEquals(listOf<Any>(listOf("b")), calls)
    }

    @Test
    fun `with every flow unticked there is nothing to turn on`() {
        show(restored())

        rule.onNodeWithText("Forward SMS").performClick()
        rule.onNodeWithText("Morning").performClick()

        rule.onNodeWithText("Turn on 0 flows").assertIsNotEnabled()
    }

    @Test
    fun `a destination nobody can know yet says so`() {
        val risks = listOf(FlowRisk(ActionType.SEND_SMS, "{{to}}"))
        show(BackupDialog.Restored(RestoreOutcome(1, 0, listOf(EnableCandidate("a", "Forward", risks)))))

        rule.onNodeWithText("{{to}} (decided when it runs)", substring = true).assertExists()
    }

    @Test
    fun `the flows a restore would replace are named`() {
        show(BackupDialog.Preview(summary(different = 1).copy(replaceNames = listOf("On this phone"))))

        rule.onNodeWithText("On this phone", substring = true).assertExists()
    }

    @Test
    fun `a flow that cannot be restored is named with the step to blame`() {
        val rejected = listOf(
            RejectedBackupFlow("Home", RejectReason.Step(2, "SEND_SMS"), "actions[1].config.phone: nope"),
            RejectedBackupFlow("", RejectReason.Other, "triggers[0].type: Unknown trigger: X"),
        )
        show(BackupDialog.Preview(summary().copy(rejected = rejected)))

        rule.onNodeWithText("Home: Step 2 “Send SMS” has settings this version cannot use").assertExists()
        rule.onNodeWithText("Unnamed flow: It has settings this version cannot use").assertExists()
        rule.onNodeWithText("actions[1].config.phone: nope").assertExists()
    }

    private fun restored() = BackupDialog.Restored(
        RestoreOutcome(
            restored = 2,
            skipped = 0,
            enableable = listOf(
                EnableCandidate("a", "Forward SMS", listOf(FlowRisk(ActionType.SEND_SMS, "0912345678"))),
                EnableCandidate("b", "Morning", emptyList()),
            ),
        ),
    )

    private fun summary(different: Int = 0) = RestoreSummary(
        createdAtMillis = null,
        newCount = 0,
        identicalCount = 0,
        differentCount = different,
        rejected = emptyList(),
        secretsIncluded = true,
    )
}
