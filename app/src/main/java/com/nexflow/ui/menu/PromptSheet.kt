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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key

/**
 * Whatever [request] asks, drawn by any window that can host a question, so every host answers
 * [MenuPickerBridge] the same way. [onDone] runs after the answer has been delivered.
 */
@Composable
fun PromptSheet(request: MenuPickerBridge.Request, onDone: () -> Unit = {}) {
    LaunchedEffect(request) { MenuPickerBridge.markShown(request) }
    val answer = { choice: String? ->
        MenuPickerBridge.deliver(request, choice)
        onDone()
    }
    // Keyed: the next question in line must not inherit this one's sheet state.
    key(request.id) {
        when (request) {
            is MenuPickerBridge.Request.Menu ->
                MenuPickerSheet(request, onSelect = answer, onDismiss = { answer(null) })
            is MenuPickerBridge.Request.TextInput ->
                InputSheet(request, onSubmit = answer, onCancel = { answer(null) })
        }
    }
}
