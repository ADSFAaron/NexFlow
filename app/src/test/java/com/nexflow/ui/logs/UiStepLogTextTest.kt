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
package com.nexflow.ui.logs

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.ExecutionStep
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiPredicates
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * What a user reads in a run log for a screen step: which element it was about, and why it
 * stopped in words rather than as a code.
 */
@RunWith(AndroidJUnit4::class)
class UiStepLogTextTest {
    private val base = ApplicationProvider.getApplicationContext<Context>()

    private fun localized(tag: String): Context =
        base.createConfigurationContext(Configuration(base.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })

    private val share = TargetSpec(Locator.Node("com.android.chrome", text = TextMatch(TextMatchMode.EXACT, "Share image")))

    private fun step(type: ActionType, config: String?) = ExecutionStep(
        logId = "log", seq = 0, actionId = "a", actionType = type, depth = 0, iteration = 0,
        status = ExecutionStatus.FAIL, errorMessage = null, note = null, resolvedConfig = config, durationMs = 0,
    )

    @Test
    fun aTapSaysWhichElementItWasAbout() {
        val config = "target: ${Json.encodeToString(share)}\nallow_clickable_ancestor: true"
        val subject = UiStepSubject.of(base, step(ActionType.UI_TAP, config))!!
        assertTrue(subject, "Share image" in subject)
        assertTrue(subject, '{' !in subject)
    }

    @Test
    fun aWaitSaysWhatItWaitedFor() {
        val predicates = listOf(UiPredicate.AppForeground("com.android.chrome"), UiPredicate.TargetPresent(share))
        val config = "${FlowInterpreter.PRECONDITIONS_KEY}: ${UiPredicates.encode(predicates)}"
        val subject = UiStepSubject.of(base, step(ActionType.UI_WAIT, config))!!
        assertTrue(subject, "Share image" in subject)
    }

    @Test
    fun noSubjectWithoutLoggedConfigOrWhenItCannotBeRead() {
        assertNull(UiStepSubject.of(base, step(ActionType.UI_TAP, null)))
        // Cut short by the log's length limit, or written by a version this one cannot read.
        assertNull(UiStepSubject.of(base, step(ActionType.UI_TAP, "target: {\"primary\":{\"kind\":\"NO")))
        assertNull(UiStepSubject.of(base, step(ActionType.UI_WAIT, "preconditions: [{\"kind\":")))
        assertNull(UiStepSubject.of(base, step(ActionType.OPEN_URL, "url: https://example.com")))
    }

    @Test
    fun aFailureIsExplainedInTheReadersLanguageAndKeepsItsCode() {
        val stored = LogText.of("ui_tap_failed", UiFailure.TARGET_NOT_ACTIONABLE)
        val english = LogMessages.render(localized("en"), stored)!!
        val chinese = LogMessages.render(localized("zh-TW"), stored)!!
        assertTrue(english, "cannot be tapped" in english && "(TARGET_NOT_ACTIONABLE)" in english)
        assertTrue(chinese, "點不了" in chinese && "(TARGET_NOT_ACTIONABLE)" in chinese)
    }

    @Test
    fun everyReasonAScreenStepCanEndWithIsExplained() {
        val context = localized("en")
        val unexplained = listOf(
            UiFailure.entries.map { it.name }, listOf("TIMEOUT", "POSTCONDITION_FAILED", "ASSERTION_FAILED",
                "OBSERVATION_UNKNOWN", "SCROLL_LIMIT", "SCROLL_NO_PROGRESS", "NOT_MET"),
        ).flatten()
            // Not a way a step ends at run time: the locator kinds are checked before the run, and the
            // image-template reader is gone.
            .filterNot { it in setOf("UNSUPPORTED_LOCATOR", "VISION_UNAVAILABLE", "ASSET_UNAVAILABLE") }
            .filter { code ->
                val text = LogMessages.render(context, LogText.of("ui_tap_failed", code))!!
                text.endsWith(code) && !text.endsWith("($code)")
            }
        assertEquals(emptyList<String>(), unexplained)
    }

    @Test
    fun aCodeThisVersionDoesNotKnowIsShownAsItIs() {
        assertEquals("Tap stopped: SOMETHING_NEW", LogMessages.render(localized("en"), LogText.of("ui_tap_failed", "SOMETHING_NEW")))
    }

    @Test
    fun aTimeoutNamesTheAppInFrontByItsLabelWhenInstalled() {
        val installed = LogMessages.render(localized("en"), LogText.of("ui_read_timeout", base.packageName, "WRONG_WINDOW"))!!
        assertTrue(installed, "(${base.packageName})" in installed && "(WRONG_WINDOW)" in installed)
        val unknown = LogMessages.render(localized("en"), LogText.of("ui_read_timeout", "?", "SERVICE_DISCONNECTED"))!!
        assertTrue(unknown, "unknown" in unknown)
        assertNotEquals(installed, unknown)
    }
}
