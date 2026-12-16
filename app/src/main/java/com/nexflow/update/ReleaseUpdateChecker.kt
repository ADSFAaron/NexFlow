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

/** One answer from the releases endpoint. */
sealed interface ReleaseFetch {
    /** The newest release's tag, exactly as the server wrote it, and the ETag of the answer. */
    data class Latest(val tag: String, val etag: String?) : ReleaseFetch

    /** The server confirmed that what we already hold is still the newest. */
    data object NotModified : ReleaseFetch
    data object Failed : ReleaseFetch
}

/**
 * Asks a release feed for the newest version and compares it with the one running (the GitHub
 * build; see `src/github/.../update`). Everything platform-specific is injected, so the rules
 * below are tested without a network or a phone.
 *
 * The rules, in the spirit of `StoreRevocationChecker`:
 *  - the automatic check runs at most once a [INTERVAL_MS], never while switched off, and never
 *    when Obtainium already tracks this app;
 *  - it is silent: a failure changes nothing the user can see, and only a success moves the clock;
 *  - a failure is not retried for [RETRY_MS], so a phone that is offline does not ask on every
 *    return to the app;
 *  - what the server said is only ever used as a version string that passed [VersionCompare];
 *    the page the user is sent to is built by [pageUrl] from that string.
 */
class ReleaseUpdateChecker(
    private val fetch: suspend (etag: String?) -> ReleaseFetch,
    private val pageUrl: (version: String) -> String,
    private val prefs: UpdatePrefs,
    private val currentVersion: String,
    private val isManagedExternally: () -> Boolean,
    private val clock: () -> Long,
) : UpdateChecker {

    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    override val state: StateFlow<UpdateState> = _state.asStateFlow()

    private val _banner = MutableStateFlow<UpdateInfo?>(null)
    override val banner: StateFlow<UpdateInfo?> = _banner.asStateFlow()

    private val _autoCheckEnabled = MutableStateFlow(prefs.enabled)
    override val autoCheckEnabled: StateFlow<Boolean> = _autoCheckEnabled.asStateFlow()

    override val autoCheckConfigurable: Boolean = true

    override val managedExternally: Boolean get() = isManagedExternally()

    private val running = Mutex()
    private var lastAttempt = 0L

    init {
        // What the last check found is still true until the app is updated, so a cold start shows
        // it at once instead of waiting for the next check to be due.
        publish()
    }

    override suspend fun checkIfDue() {
        if (!prefs.enabled || isManagedExternally()) return
        val now = clock()
        val checked = prefs.checkedAt
        // A last-check time in the future (the clock was set back) counts as never.
        if (checked in 1..now && now - checked < INTERVAL_MS) return
        if (lastAttempt in 1..now && now - lastAttempt < RETRY_MS) return
        check(now, announce = false)
    }

    override suspend fun checkNow() {
        val now = clock()
        // Tapping the row again while it is still answering, or the instant it has, asks nothing.
        if (lastAttempt in 1..now && now - lastAttempt < MANUAL_GAP_MS) return
        check(now, announce = true)
    }

    override fun skip(id: String) {
        prefs.skipped = id
        publish()
    }

    override fun setAutoCheckEnabled(enabled: Boolean) {
        prefs.enabled = enabled
        _autoCheckEnabled.value = enabled
    }

    private suspend fun check(now: Long, announce: Boolean) {
        if (!running.tryLock()) return
        try {
            lastAttempt = now
            if (announce) _state.value = UpdateState.Checking
            val answer = try {
                // An ETag is only worth sending alongside the answer it belongs to.
                fetch(prefs.etag.takeIf { prefs.latestVersion != null })
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                ReleaseFetch.Failed
            }
            when (answer) {
                is ReleaseFetch.Latest -> {
                    val version = VersionCompare.normalize(answer.tag)
                    if (version == null) {
                        failed(announce)
                    } else {
                        prefs.latestVersion = version
                        prefs.etag = answer.etag
                        prefs.checkedAt = now
                        publish()
                    }
                }

                ReleaseFetch.NotModified -> {
                    prefs.checkedAt = now
                    publish()
                }

                ReleaseFetch.Failed -> failed(announce)
            }
        } finally {
            running.unlock()
        }
    }

    private fun failed(announce: Boolean) {
        if (announce) _state.value = UpdateState.Failed else publish()
    }

    /** Derives what to show from what is remembered, so state and banner can never disagree. */
    private fun publish() {
        val latest = prefs.latestVersion
        val next = when {
            latest != null && VersionCompare.isNewer(latest, currentVersion) ->
                UpdateState.Available(UpdateInfo(id = latest, displayVersion = latest, uri = pageUrl(latest)))

            prefs.checkedAt > 0 -> UpdateState.UpToDate(prefs.checkedAt)
            else -> UpdateState.Idle
        }
        _state.value = next
        _banner.value = (next as? UpdateState.Available)?.info
            ?.takeIf { it.id != prefs.skipped && !isManagedExternally() }
    }

    companion object {
        const val INTERVAL_MS = 24 * 60 * 60 * 1000L
        const val RETRY_MS = 30 * 60 * 1000L
        const val MANUAL_GAP_MS = 10 * 1000L
    }
}
