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
package com.nexflow.service

/**
 * Tells "the user went to another app" from "the app they tapped in opened another".
 *
 * Only the first needs a step of its own in a recording: a replay has no one to open the next app
 * for it. The second is already covered, because the tap that opened it is replayed and the next
 * step waits for that app to be in front.
 *
 * The user's own switch is recognised two ways: they passed through the home screen, recents or
 * the system UI (which the recorder otherwise ignores), or the new app's window appeared well
 * after their last action, too late to be the result of it (a gesture-bar swipe goes straight
 * from app to app and shows neither).
 */
internal class AppSwitchTracker {
    private var current: String? = null
    private var lastActionAt = 0L
    private var leftViaSystem = false
    private var candidate: String? = null
    private var candidateAt = 0L

    fun reset() {
        current = null
        lastActionAt = 0L
        leftViaSystem = false
        candidate = null
        candidateAt = 0L
    }

    /** A window of the home screen, recents or system UI came up. */
    fun onSystemWindow() {
        leftViaSystem = true
    }

    /** A window of a recordable app came up at [at] (event time, ms). */
    fun onWindow(pkg: String, at: Long) {
        if (pkg == current) return
        candidate = pkg
        candidateAt = at
    }

    /**
     * Call before [beforeStep]. A screen with no launcher entry (a share sheet, a chooser) came up
     * well after the user's last recorded action, and they did not pass through the system to get
     * there: something they tapped never reached the recording.
     * @return the package that tap was in, or null when nothing was missed.
     */
    fun missedActionIn(pkg: String, launchable: Boolean): String? {
        val previous = current ?: return null
        val missed = pkg != previous && !launchable && !leftViaSystem &&
            candidate == pkg && candidateAt - lastActionAt > LAUNCH_WINDOW_MS
        return previous.takeIf { missed }
    }

    /**
     * Call before recording a step in [pkg] at [at].
     * @param launchable whether [pkg] has a launcher entry; a share sheet or permission dialog has
     * none and cannot be brought forward by launching it.
     * @return true when a step switching to [pkg] must come first.
     */
    fun beforeStep(pkg: String, at: Long, launchable: Boolean): Boolean {
        val previous = current
        val switched = previous != null && pkg != previous && launchable &&
            (leftViaSystem || (candidate == pkg && candidateAt - lastActionAt > LAUNCH_WINDOW_MS))
        current = pkg
        lastActionAt = at
        leftViaSystem = false
        candidate = null
        return switched
    }

    companion object {
        /** An app that opens within this long of the user's last action was opened by it. */
        const val LAUNCH_WINDOW_MS = 3_000L
    }
}
