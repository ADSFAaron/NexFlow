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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex

/** What an app store says about this app. */
sealed interface StoreAnswer {
    /** A newer build is on offer; [versionCode] is all the store reveals about it. */
    data class Newer(val versionCode: Long) : StoreAnswer
    data object UpToDate : StoreAnswer

    /** The store could not be asked (not installed from it, offline, no store app). */
    data object Failed : StoreAnswer
}

/**
 * Update checking for a build that is distributed through an app store (the Google Play build).
 * The store is the only authority on what it has published, so this never looks at GitHub: a
 * GitHub release can be ahead of the store, and sending people to the store for a version that
 * is not there yet would be wrong. The store is also the only place such a build may be updated
 * from.
 *
 * Asking the store is a call to an app already on the phone, not a request this app makes to a
 * server, so there is no daily interval and nothing for the user to switch off.
 */
class StoreQueryUpdateChecker(
    private val query: suspend () -> StoreAnswer,
    private val storeUri: String,
    private val storeFallbackUri: String,
    private val prefs: UpdatePrefs,
    private val clock: () -> Long,
) : UpdateChecker {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _banner = MutableStateFlow<UpdateInfo?>(null)
    override val banner: StateFlow<UpdateInfo?> = _banner.asStateFlow()

    override val autoCheckConfigurable: Boolean = false
    override val autoCheckEnabled: StateFlow<Boolean> = MutableStateFlow(true).asStateFlow()
    override val managedExternally: Boolean = false

    private val running = Mutex()

    override suspend fun checkIfDue() = check(announce = false)

    override suspend fun checkNow() = check(announce = true)

    override fun skip(id: String) {
        prefs.skipped = id
        val current = _state.value
        if (current is UpdateState.Available) _banner.value = current.info.takeIf { it.id != id }
    }

    // Not the user's to switch: the question goes to the Play Store app, not to a server of ours.
    override fun setAutoCheckEnabled(enabled: Boolean) = Unit

    private suspend fun check(announce: Boolean) {
        if (!running.tryLock()) return
        try {
            if (announce) _state.value = UpdateState.Checking
            val answer = try {
                query()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                StoreAnswer.Failed
            }
            when (answer) {
                is StoreAnswer.Newer -> {
                    val info = UpdateInfo(
                        id = answer.versionCode.toString(),
                        displayVersion = null,
                        uri = storeUri,
                        fallbackUri = storeFallbackUri,
                    )
                    _state.value = UpdateState.Available(info)
                    _banner.value = info.takeIf { it.id != prefs.skipped }
                }

                StoreAnswer.UpToDate -> {
                    _state.value = UpdateState.UpToDate(clock())
                    _banner.value = null
                }

                // Silent unless the user asked; an earlier answer stands.
                StoreAnswer.Failed -> if (announce) _state.value = UpdateState.Failed
            }
        } finally {
            running.unlock()
        }
    }
}
