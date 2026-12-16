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
import com.nexflow.core.flowschema.TargetSpec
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
 *
 * And a page longer than the screen has its target present but scrolled out of view
 * ([UiNode.visible] false). The recording did not keep the scroll the user made, so the step
 * asks the page to bring the target into view itself ([revealTarget]) while it waits.
 */

/** 12 looks, 250 ms apart: about three seconds for a target that is present to become usable. */
private const val ACTIONABLE_LOOKS = 12
private const val ACTIONABLE_POLL_MS = 250L
private const val FOREGROUND_LOOKUP_MS = 1_000L

/** [revealTarget] reads the screen again, so it runs on the first failed look and every fourth after. */
private const val REVEAL_EVERY = 4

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
 *
 * [reveal] runs now and then between looks when the target was found but is not usable, to
 * bring it into view; it must not send anything that changes the app's state.
 */
internal suspend fun <T> awaitActionable(
    run: RunContext,
    reveal: (suspend () -> Unit)? = null,
    attempt: suspend () -> UiResult<T>,
): UiResult<T> {
    var looks = 1
    while (true) {
        val result = attempt()
        val waitable = result is UiResult.Failed && result.reason in RETRYABLE_BEFORE_DISPATCH &&
            run.pendingUiDispatch == null
        if (!waitable || looks >= ACTIONABLE_LOOKS) return result
        if (reveal != null && result.reason == UiFailure.TARGET_NOT_ACTIONABLE && (looks - 1) % REVEAL_EVERY == 0) reveal()
        looks++
        delay(ACTIONABLE_POLL_MS)
    }
}

/**
 * Asks the app to scroll [target] into view when it is on the page but outside the visible part
 * of it. Scrolling a page is not a change to it, so this is neither logged as a dispatch nor
 * counted as one: the run may still look again and act. Failure is ignored — the next look
 * reports whatever is still wrong.
 */
internal suspend fun UiNodeDriver.revealTarget(
    app: String,
    target: TargetSpec,
    accepts: (ScreenSnapshot) -> Boolean,
) {
    val snapshot = (observe(app) as? UiResult.Available)?.value ?: return
    val match = (NodeSelector.resolve(snapshot, target) as? UiResult.Available)?.value ?: return
    if (match.node.visible) return
    perform(snapshot, target, NodeCommand.ShowOnScreen, accepts, onDispatchStarted = {})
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
