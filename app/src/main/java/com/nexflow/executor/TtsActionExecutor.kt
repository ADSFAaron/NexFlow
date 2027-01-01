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
package com.nexflow.executor

import kotlinx.coroutines.withTimeoutOrNull
import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import kotlin.coroutines.resume
import com.nexflow.core.automation.LogText

class TtsActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActionExecutor {

    override val supportedType = ActionType.TTS

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val text = action.config["text"]?.takeIf { it.isNotBlank() }
            ?: return ActionResult.Skipped(LogText.of("text_blank"))

        if (text.length > TextToSpeech.getMaxSpeechInputLength()) {
            return ActionResult.Failure(LogText.of("tts_too_long", TextToSpeech.getMaxSpeechInputLength()))
        }
        // Some engines never call back at all, which would hold the run for good.
        return withTimeoutOrNull(START_TIMEOUT_MS + text.length * MS_PER_CHARACTER) { speak(text) }
            ?: ActionResult.Failure(LogText.of("tts_timeout"))
    }

    private suspend fun speak(text: String): ActionResult = suspendCancellableCoroutine { cont ->
        var tts: TextToSpeech? = null
        fun finish(result: ActionResult) {
            if (!cont.isActive) return
            tts?.stop()
            tts?.shutdown()
            cont.resume(result)
        }
        tts = TextToSpeech(context) { status ->
            if (status != TextToSpeech.SUCCESS) {
                finish(ActionResult.Failure(LogText.of("tts_init", status)))
                return@TextToSpeech
            }
            val engine = tts ?: return@TextToSpeech
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) = finish(ActionResult.Success)
                override fun onStop(id: String?, interrupted: Boolean) =
                    finish(ActionResult.Skipped(LogText.of("tts_interrupted")))

                @Deprecated("Deprecated in API level 21")
                override fun onError(id: String?) = finish(ActionResult.Failure(LogText.of("tts_error")))
            })
            val queued = engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nf_${System.currentTimeMillis()}")
            if (queued != TextToSpeech.SUCCESS) finish(ActionResult.Failure(LogText.of("tts_error")))
        }
        cont.invokeOnCancellation { tts?.stop(); tts?.shutdown() }
    }

    private companion object {
        const val START_TIMEOUT_MS = 30_000L

        /** Generous: slow speech in any language is under this per character. */
        const val MS_PER_CHARACTER = 500L
    }
}
