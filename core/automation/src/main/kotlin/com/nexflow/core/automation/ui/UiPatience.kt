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
package com.nexflow.core.automation.ui

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.executor.ActionResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * What the screen steps do when the target is there but not yet usable, and how they explain
 * themselves when time runs out.
 *
 * A wait proves a node is *present*; acting on it also needs it visible, enabled and clickable.
 * A page that has just drawn its text, or a button that is still enabling, passes the first and
 * not yet the second, and the same step succeeds a moment later.
 *
 * A screen that never stops redrawing (a banner rotating, a spinner, a feed loading) does the
 * same from the other side: every content-change event retires the snapshot a step is about to
 * act on, so the look-then-act window can lose the race several times in a row before it wins.
 *
 * A browser does it a third way: focusing a web field raises the keyboard or an autofill list,
 * and for a moment the page's window is not the active one ([UiFailure.WRONG_WINDOW]) before it
 * is again. The wait steps already ride that out; the acting steps now do too.
 */

/** 12 looks, 250 ms apart: about three seconds for a target that is present to become usable. */
private const val ACTIONABLE_LOOKS = 12
private const val ACTIONABLE_POLL_MS = 250L
private const val FOREGROUND_LOOKUP_MS = 1_000L

private val RETRYABLE_BEFORE_DISPATCH = setOf(
    UiFailure.TARGET_NOT_ACTIONABLE, UiFailure.STALE_SNAPSHOT, UiFailure.WRONG_WINDOW,
)

/** [LastRead.outcome] for a screen that was read fine but did not show what the step needed. */
internal const val READ_NOT_MET = "NOT_MET"

/**
 * Runs [attempt] again while it reports one of [RETRYABLE_BEFORE_DISPATCH], up to three seconds,
 * and only while nothing has been sent to Android: after that, looking again could repeat an
 * action. The last answer is returned if the target never becomes usable, the screen never holds
 * still, or the app never comes back to the front.
 */
internal suspend fun <T> awaitActionable(run: RunContext, attempt: suspend () -> UiResult<T>): UiResult<T> {
    var looks = 1
    while (true) {
        val result = attempt()
        val waitable = result is UiResult.Failed && result.reason in RETRYABLE_BEFORE_DISPATCH &&
            run.pendingUiDispatch == null
        if (!waitable || looks >= ACTIONABLE_LOOKS) return result
        looks++
        delay(ACTIONABLE_POLL_MS)
    }
}

/** How the most recent screen read ended: a [UiFailure] name, or [READ_NOT_MET] for a read that worked. */
internal class LastRead {
    var outcome: String? = null

    fun record(result: UiResult<*>) {
        outcome = (result as? UiResult.Failed)?.reason?.name ?: READ_NOT_MET
    }
}

/**
 * A step that ran out of time is the failure people most need explained: was the app never in
 * front, was the screen unreadable, or was it simply not showing the target. Who is in front is
 * asked once, now, since [UiNodeDriver.observe] only reports that it was not the expected app.
 */
internal suspend fun UiNodeDriver.timedOut(lastRead: LastRead): ActionResult.Failure {
    val front = withTimeoutOrNull(FOREGROUND_LOOKUP_MS) { foregroundPackage() }
    return ActionResult.Failure(LogText.of("ui_read_timeout", front ?: "?", lastRead.outcome ?: "NONE"))
}
