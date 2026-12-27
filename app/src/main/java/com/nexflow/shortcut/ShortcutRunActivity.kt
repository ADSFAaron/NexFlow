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

import android.os.BadParcelableException
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.lifecycleScope
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.service.FlowExecutionService
import com.nexflow.ui.menu.RunHostActivity
import com.nexflow.ui.theme.NexFlowTheme
import kotlinx.coroutines.launch
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * What a home-screen (or long-press) shortcut opens: it runs the flow and shows nothing —
 * the user stays on their launcher. The app UI is never brought up; a question the flow asks
 * slides up over the home screen (see [RunHostActivity]).
 */
@AndroidEntryPoint
class ShortcutRunActivity : RunHostActivity() {
    @Inject lateinit var repository: FlowRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setPassThrough(true)
        val payload = try {
            intent?.takeIf { it.action == FlowExecutionService.ACTION_RUN_FLOW }
                ?.getStringExtra(FlowExecutionService.EXTRA_FLOW_ID)?.takeIf { it.length <= 100 }?.let { id ->
                    id to intent.getStringExtra(ShortcutApproval.EXTRA_PROOF)
                }
        } catch (_: BadParcelableException) {
            null
        }
        if (payload == null) {
            finish()
            return
        }
        val (flowId, proof) = payload
        lifecycleScope.launch {
            // This activity is exported, so anything can send the intent. The proof is what
            // says NexFlow built it; a flow id is only a name and proves nothing.
            val approved = ShortcutApproval.allows(this@ShortcutRunActivity, flowId, proof) &&
                repository.getById(flowId) != null
            if (approved && !isFinishing) {
                startRun(flowId, savedInstanceState)
            } else {
                finish()
            }
        }
    }

    private fun startRun(flowId: String, savedInstanceState: Bundle?) {
        // Launchers rank their shortcut suggestions by this. Only on a real tap: a recreated
        // instance is the same tap coming back.
        if (savedInstanceState == null) {
            runCatching { ShortcutManagerCompat.reportShortcutUsed(this, PinShortcutHelper.shortcutId(flowId)) }
        }
        setContent { NexFlowTheme { HostedPrompt() } }
        // A recreated instance (process death) keeps the original token so it still learns when
        // the run it already started ends.
        hostRun(flowId, restoredToken(savedInstanceState))
    }
}
