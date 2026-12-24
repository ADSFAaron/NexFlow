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
package com.nexflow.data.backup

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * "Take the user to the backup", asked from outside the Settings page: a banner on the flow list
 * or a tap on the reminder notification. It stays set until Settings has opened the export dialog.
 */
object BackupRequests {
    private val _export = MutableStateFlow(false)
    val export: StateFlow<Boolean> = _export.asStateFlow()

    fun requestExport() {
        _export.value = true
    }

    fun consumeExport() {
        _export.value = false
    }
}
