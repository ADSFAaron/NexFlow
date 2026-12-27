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
package com.nexflow.share

import android.os.Bundle
import android.widget.Toast
import androidx.activity.compose.setContent
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.service.FlowExecutionService.RunEnd
import com.nexflow.ui.menu.RunHostActivity
import com.nexflow.ui.theme.NexFlowTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Where "Share → NexFlow" lands, reached only through the [ShareDispatch] alias.
 *
 * Any app can send here, so receiving never runs anything: the user sees what arrived, may change
 * it, and taps the flow that should get it. The window then stays as that run's host.
 */
@AndroidEntryPoint
class ShareReceiveActivity : RunHostActivity() {
    @Inject lateinit var repository: FlowRepository

    private var choosing by mutableStateOf(true)

    /** Leaving while still choosing keeps the sheet for when the user comes back. */
    override val finishOnStop: Boolean get() = !choosing

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val running = restoredToken(savedInstanceState)
        val content = SharedContent.from(intent)
        if (running == null && content == null) {
            finish()
            return
        }
        choosing = running == null

        setContent {
            NexFlowTheme {
                if (choosing && content != null) {
                    val flows by remember {
                        repository.observeEnabled().map { all -> all.filter { it.acceptsShare } }
                    }.collectAsState(initial = null)
                    ShareSheet(
                        initialText = content.text,
                        truncated = content.truncated,
                        flows = flows,
                        onPick = { flow, text -> run(flow, text, content.title) },
                        onDismiss = { finish() },
                    )
                } else {
                    HostedPrompt()
                }
            }
        }
        // Only the token matters for a run that is already going.
        if (running != null) hostRun(flowId = "", restoredToken = running)
    }

    private fun run(flow: Flow, text: String, title: String) {
        if (!choosing) return
        choosing = false
        hostRun(
            flowId = flow.id,
            restoredToken = null,
            triggerVariables = shareVariables(text, title),
            onEnd = { end, asked -> report(flow.name, end, asked) },
        )
    }

    /** There is no app screen here to show why nothing happened. */
    private fun report(flowName: String, end: RunEnd, asked: Boolean) {
        val message = when {
            end == RunEnd.NOT_STARTED -> R.string.share_flow_busy
            // Skipped after a question means the user cancelled it, which needs no explaining.
            end == RunEnd.SKIPPED && !asked -> R.string.share_flow_skipped
            else -> return
        }
        Toast.makeText(applicationContext, getString(message, flowName), Toast.LENGTH_LONG).show()
    }
}
