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
package com.nexflow.ui.menu

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import com.nexflow.service.FlowExecutionService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * A transparent window that starts a run and stays alive, invisible, for as long as it lasts.
 * That is the point: a question needs a window, and the system only lets an app open one from the
 * background while it already has a visible one.
 *
 * While no question is pending the window is flagged not-touchable and not-focusable, so whatever
 * is underneath stays fully usable; the flags are cleared only for the sheet itself.
 */
abstract class RunHostActivity : ComponentActivity() {

    private var resumed by mutableStateOf(false)
    private var attachedAsHost = false

    /** The question this window put on screen; the only one it may answer. */
    private var displayed: MenuPickerBridge.Request? = null

    /** Whether leaving the screen ends this window; false while it still has something of its own to show. */
    protected open val finishOnStop: Boolean get() = true

    /** Set once a run has been handed to this window. */
    protected var runToken: String? = null
        private set

    /** The token of a run started before the system recreated this window, if any. */
    protected fun restoredToken(savedInstanceState: Bundle?): String? = savedInstanceState?.getString(KEY_RUN_TOKEN)

    /**
     * Hosts a run of [flowId] until it ends, then finishes. With a [restoredToken] the run is
     * already going and is only waited for — it must not be started a second time.
     *
     * @param onEnd how it ended; `asked` is whether this window showed a question on the way.
     */
    protected fun hostRun(
        flowId: String,
        restoredToken: String?,
        triggerVariables: Map<String, String> = emptyMap(),
        onEnd: (end: FlowExecutionService.RunEnd, asked: Boolean) -> Unit = { _, _ -> },
    ) {
        setPassThrough(true)
        MenuPickerBridge.attachHost()
        attachedAsHost = true

        val token = restoredToken ?: UUID.randomUUID().toString()
        runToken = token
        lifecycleScope.launch {
            val finished = FlowExecutionService.runFinished.first { it.token == token }
            onEnd(finished.end, displayed != null)
            finish()
        }
        if (restoredToken == null &&
            !FlowExecutionService.runFlow(
                this,
                flowId,
                triggerVariables = triggerVariables,
                runToken = token,
            )
        ) {
            finish()
        }
    }

    /** Draws whatever the run asks. */
    @Composable
    protected fun HostedPrompt() {
        val request by MenuPickerBridge.request.collectAsState()
        // Only the visible instance renders: two taps in a row stack two hosts, and the one
        // underneath must not put a sheet in a window nobody can see.
        val prompt = request?.takeIf { resumed }
        LaunchedEffect(prompt) {
            setPassThrough(prompt == null)
            if (prompt != null) displayed = prompt
        }
        if (prompt != null) PromptSheet(prompt)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        runToken?.let { outState.putString(KEY_RUN_TOKEN, it) }
    }

    override fun onResume() {
        super.onResume()
        resumed = true
    }

    override fun onPause() {
        super.onPause()
        resumed = false
    }

    override fun onStop() {
        super.onStop()
        // The user moved on to something else. An invisible host that is no longer on screen
        // cannot legally open a sheet any more, and lingering would strand a later question —
        // and the flow suspended on it — forever. Let go; the run itself carries on in the
        // service. A half-typed answer is kept and a notification leads back to it.
        (displayed as? MenuPickerBridge.Request.TextInput)?.let(MenuPickerBridge::hide)
        if (finishOnStop && !isFinishing) finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (attachedAsHost) MenuPickerBridge.detachHost()
        // Going away for good with a menu still open (task swiped away, activity killed) would
        // leave the flow suspended forever — treat it as a dismissal.
        // deliver() ignores it unless that menu is still the pending one.
        if (isFinishing) (displayed as? MenuPickerBridge.Request.Menu)?.let { MenuPickerBridge.deliver(it, null) }
    }

    protected fun setPassThrough(enabled: Boolean) {
        val flags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        if (enabled) window.addFlags(flags) else window.clearFlags(flags)
    }

    private companion object {
        const val KEY_RUN_TOKEN = "run_token"
    }
}
