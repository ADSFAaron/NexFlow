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

import android.content.Context
import android.media.AudioManager
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlin.math.roundToInt
import com.nexflow.core.automation.LogText

/**
 * Sets a stream's volume from a percentage of that stream's range on *this* device.
 *
 * Percent rather than a step number, because a step number does not mean the same thing twice:
 * on the phone this was written against, media has 30 steps and the ringer has 7, and other
 * phones differ again. A flow that stored "15" was asking for full volume on a 15-step device
 * and half volume on a 30-step one — and flows are made to be exported, imported and generated.
 */
class VolumeActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActionExecutor {

    override val supportedType = ActionType.VOLUME_ADJUST

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val stream = streamOf(action.config["stream"])
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val maxVolume = am.getStreamMaxVolume(stream)

        val percent = action.config[PERCENT_KEY]?.toIntOrNull()
            ?: return ActionResult.Failure(LogText.of("volume_no_level"))
        val target = stepsFor(percent, maxVolume)

        return try {
            am.setStreamVolume(stream, target.coerceIn(0, maxVolume), 0)
            ActionResult.Success
        } catch (e: SecurityException) {
            ActionResult.Failure(LogText.of("volume_dnd", e.message), e)
        }
    }

    companion object {
        const val PERCENT_KEY = "volume_percent"

        fun streamOf(name: String?): Int = when (name?.uppercase()) {
            "RING" -> AudioManager.STREAM_RING
            "ALARM" -> AudioManager.STREAM_ALARM
            "NOTIFICATION" -> AudioManager.STREAM_NOTIFICATION
            else -> AudioManager.STREAM_MUSIC
        }

        /** How many steps [name]'s stream has on this device. */
        fun maxVolume(context: Context, name: String?): Int =
            (context.getSystemService(Context.AUDIO_SERVICE) as AudioManager).getStreamMaxVolume(streamOf(name))

        /**
         * Rounds rather than truncates: on a 7-step ringer, 100% must land on 7 and 50% on 4,
         * where truncating would quietly cap the slider one notch below the top.
         */
        fun stepsFor(percent: Int, maxVolume: Int): Int =
            (percent.coerceIn(0, 100) / 100f * maxVolume).roundToInt()
    }
}
