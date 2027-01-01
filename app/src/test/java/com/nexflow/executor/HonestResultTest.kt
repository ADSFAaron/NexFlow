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

import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.Context
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowTextToSpeech

/** A step that could not do what it says reports why, instead of passing as done. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class HonestResultTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private fun step(type: ActionType, vararg config: Pair<String, String>) =
        Action("a", type, config.toMap(), 0, true)

    private suspend fun ActionExecutor.run(vararg config: Pair<String, String>) =
        execute(step(supportedType, *config), mutableMapOf("empty" to ""))

    private fun skipped(code: String) = ActionResult.Skipped(LogText.of(code))

    private fun failure(code: String, vararg args: Any) = ActionResult.Failure(LogText.of(code, *args))

    @Test
    fun `a step with nothing filled in says so`() = runTest {
        assertEquals(skipped("text_blank"), ToastActionExecutor(context).run("message" to " "))
        assertEquals(skipped("text_blank"), ClipboardActionExecutor(context).run())
        assertEquals(skipped("text_blank"), TtsActionExecutor(context).run("text" to ""))
    }

    @Test
    fun `a wait that is not a number fails instead of not waiting`() = runTest {
        val delay = DelayActionExecutor()
        listOf("soon", "NaN", "{{unknown}}").forEach { value ->
            assertEquals(value, failure("delay_bad_value", value), delay.run("duration_value" to value))
        }
        // A variable that turned out empty is not a wait of zero either.
        assertEquals(ActionResult.Success, delay.run("duration_value" to ""))
        assertEquals(ActionResult.Success, delay.run("duration_value" to " 5 "))
    }

    @Test
    fun `opening the Bluetooth screen is not switching Bluetooth`() = runTest {
        val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        shadowOf(adapter).setEnabled(false)
        assertEquals(skipped("bt_manual"), BluetoothActionExecutor(context).run("state" to "ON"))
        // Already where it was asked to be, so there was nothing left undone.
        assertEquals(ActionResult.Success, BluetoothActionExecutor(context).run("state" to "OFF"))
    }

    @Test
    fun `speech that never starts gives up`() = runTest {
        assertEquals(failure("tts_timeout"), TtsActionExecutor(context).run("text" to "hello"))
    }

    @Test
    fun `speech the engine refuses fails at once`() = runTest {
        val tooLong = "a".repeat(TextToSpeech.getMaxSpeechInputLength() + 1)
        assertEquals(
            failure("tts_too_long", TextToSpeech.getMaxSpeechInputLength()),
            TtsActionExecutor(context).run("text" to tooLong),
        )
        val result = async { TtsActionExecutor(context).run("text" to "hello") }
        runCurrent()
        shadowOf(ShadowTextToSpeech.getLastTextToSpeechInstance()).onInitListener.onInit(TextToSpeech.ERROR)
        advanceUntilIdle()
        assertEquals(failure("tts_init", TextToSpeech.ERROR), result.await())
    }
}
