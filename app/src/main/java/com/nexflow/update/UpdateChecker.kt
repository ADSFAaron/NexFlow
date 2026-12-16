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
package com.nexflow.update

import kotlinx.coroutines.flow.StateFlow

/**
 * A newer build that exists. [id] is what "skip this version" remembers; [displayVersion] is what
 * the user reads, and is null when the source only knows a version code (Google Play).
 *
 * [uri] is built by the app — never taken from a server's answer — and [fallbackUri] is tried
 * when nothing can open [uri] (a phone without the Play Store app).
 */
data class UpdateInfo(
    val id: String,
    val displayVersion: String?,
    val uri: String,
    val fallbackUri: String? = null,
)

sealed interface UpdateState {
    /** Nothing has been checked yet. */
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val checkedAt: Long) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState

    /** Only ever shown after the user asked: an automatic check that fails says nothing. */
    data object Failed : UpdateState
}

/**
 * Knows whether a newer build exists. Two implementations, one per distribution: the GitHub
 * build asks GitHub's releases, the Play build asks Google Play (which is also the only place a
 * Play build may be updated from). The UI sees only this.
 *
 * Automatic checks run only while the app is on screen (see MainActivity): the app makes no
 * network request nobody is looking at.
 */
interface UpdateChecker {
    val state: StateFlow<UpdateState>

    /** The update to put in front of the user unprompted; null when there is none, or it was skipped. */
    val banner: StateFlow<UpdateInfo?>

    /** Whether the user can turn automatic checking off (the GitHub build); false when it is not ours to ask. */
    val autoCheckConfigurable: Boolean
    val autoCheckEnabled: StateFlow<Boolean>

    /** Another app (Obtainium) already tracks and installs updates for this one. */
    val managedExternally: Boolean

    /** The automatic check: throttled, silent on failure, and a no-op when switched off. */
    suspend fun checkIfDue()

    /** The user asked. Not throttled by the daily interval, and always reports how it ended. */
    suspend fun checkNow()

    /** Stop putting [id] in front of the user; a later version is offered again. */
    fun skip(id: String)

    fun setAutoCheckEnabled(enabled: Boolean)
}
