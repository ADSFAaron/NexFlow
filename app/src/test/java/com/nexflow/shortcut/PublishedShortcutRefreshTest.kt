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
package com.nexflow.shortcut

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.MainActivity
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.service.FlowExecutionService
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Shortcuts made before a proof existed have to be rewritten, or ShortcutRunActivity refuses
 * them and the icon on the user's home screen silently stops doing anything.
 */
@RunWith(AndroidJUnit4::class)
class PublishedShortcutRefreshTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(ShortcutManager::class.java)
    private val repository = mockk<FlowRepository> {
        every { observeAll() } returns flowOf(listOf(flow("a"), flow("b")))
    }

    private fun flow(id: String) = Flow(
        id = id, schemaVersion = 2, name = "Flow $id", description = "", author = null,
        tags = emptyList(), enabled = true, createdAt = 0L, updatedAt = 0L, triggers = emptyList(),
        triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = emptyList(),
        variables = emptyList(),
    )

    /** What versions up to 1.2 published: MainActivity as the target and no proof. */
    private fun oldShortcut(flowId: String): ShortcutInfo =
        ShortcutInfo.Builder(context, PinShortcutHelper.shortcutId(flowId))
            .setShortLabel("old")
            .setIntent(
                Intent(context, MainActivity::class.java)
                    .setAction(FlowExecutionService.ACTION_RUN_FLOW)
                    .putExtra(FlowExecutionService.EXTRA_FLOW_ID, flowId),
            )
            .build()

    private fun refresh() = runBlocking {
        ShortcutSyncManager(context, repository).refreshPublishedShortcuts()
    }

    private fun assertRunsThroughTheShortcutActivity(flowId: String, shortcuts: List<ShortcutInfo>) {
        val intent = shortcuts.single { it.id == PinShortcutHelper.shortcutId(flowId) }.intent!!
        assertEquals(ShortcutRunActivity::class.java.name, intent.component?.className)
        assertTrue(
            ShortcutApproval.allows(context, flowId, intent.getStringExtra(ShortcutApproval.EXTRA_PROOF)),
        )
    }

    @Test
    fun `an old pinned shortcut is rewritten with a proof`() {
        manager.requestPinShortcut(oldShortcut("a"), null)

        refresh()

        assertRunsThroughTheShortcutActivity("a", manager.pinnedShortcuts)
    }

    @Test
    fun `an old long-press shortcut is rewritten with a proof`() {
        manager.dynamicShortcuts = listOf(oldShortcut("b"))

        refresh()

        assertRunsThroughTheShortcutActivity("b", manager.dynamicShortcuts)
    }
}
