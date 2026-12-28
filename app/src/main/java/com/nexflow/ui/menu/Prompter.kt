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

import android.content.Context
import android.content.Intent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Puts a question in front of the user from wherever a flow happens to be running. */
@Singleton
class Prompter @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val waitingNotifier: MenuWaitingNotifier,
) {
    /**
     * When a NexFlow window is already up (a shortcut run's transparent host, or the app itself) it
     * renders the sheet inline; only otherwise do we start the trampoline. If the system refuses
     * that start — silently, as it does for a background activity start — a notification takes
     * over: tapping it is always allowed to open the sheet.
     */
    suspend fun ask(request: MenuPickerBridge.Request): MenuPickerBridge.Answer =
        MenuPickerBridge.awaitChoice(
            request = request,
            launchFallback = {
                context.startActivity(
                    Intent(context, MenuPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            },
            onNotShown = {
                waitingNotifier.show(request.title, request is MenuPickerBridge.Request.TextInput)
            },
            onSettled = { waitingNotifier.clear() },
        )
}
