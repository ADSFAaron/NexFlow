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

import com.nexflow.core.automation.LogText
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.provider.Settings
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject

class WifiActionExecutor @Inject constructor(
    @ApplicationContext private val context: Context,
) : ActionExecutor {

    override val supportedType = ActionType.WIFI_TOGGLE

    @SuppressLint("WifiManagerPotentialLeak")
    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val wm = context.getSystemService(Context.WIFI_SERVICE) as WifiManager
        val current = wm.isWifiEnabled
        val targetOn = when (action.config["state"]?.uppercase()) {
            "ON" -> true
            "OFF" -> false
            else -> !current
        }

        if (targetOn == current) return ActionResult.Success

        // Android 10+ restricts setWifiEnabled() for non-system apps; try anyway for OEM ROMs.
        @Suppress("DEPRECATION")
        if (wm.setWifiEnabled(targetOn)) return ActionResult.Success

        // Fallback: surface the system Wi-Fi quick-settings panel for user confirmation.
        context.startActivity(
            Intent(Settings.Panel.ACTION_WIFI).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            },
        )
        // Opening the panel is not switching it: the user still has to.
        return ActionResult.Skipped(LogText.of("wifi_manual"))
    }
}
