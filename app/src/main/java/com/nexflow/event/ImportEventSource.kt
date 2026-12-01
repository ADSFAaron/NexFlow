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
package com.nexflow.event

import android.net.Uri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface ImportPayload {
    data class Document(val uri: Uri) : ImportPayload
    data class Text(val content: String) : ImportPayload
}

/** Delivers a share or file-open request to the confirmation dialog before it is read. */
object ImportEventSource {
    private val pending = MutableStateFlow<ImportPayload?>(null)
    val pendingContent: StateFlow<ImportPayload?> = pending.asStateFlow()

    fun push(payload: ImportPayload) { pending.value = payload }
    fun clear() { pending.value = null }
}
