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

import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.WindowKind
import kotlinx.coroutines.delay
import kotlin.time.TimeMark
import kotlin.time.TimeSource

internal enum class Truth { TRUE, FALSE, UNKNOWN }

internal fun TargetSpec.supportsNodes(packageName: String): Boolean =
    (occurrence ?: 0) >= 0 && (listOf(primary) + alternatives).all {
        it is Locator.Node && it.window == WindowKind.APP && it.packageName == packageName
    }

internal fun UiPredicate.supportedIn(packageName: String): Boolean = when (this) {
    is UiPredicate.AppForeground -> this.packageName == packageName
    is UiPredicate.ForTarget -> target.supportsNodes(packageName)
    UiPredicate.ScreenUnlocked -> true
    is UiPredicate.RegionStable -> false
}

internal fun ScreenSnapshot.accepts(predicates: List<UiPredicate>, app: String): Boolean =
    evaluate(predicates, app) == Truth.TRUE

internal fun ScreenSnapshot.evaluate(predicates: List<UiPredicate>, app: String): Truth {
    if (identity.packageName != app) return Truth.UNKNOWN
    var unknown = false
    for (predicate in predicates) {
        val result = when (predicate) {
            is UiPredicate.AppForeground -> (identity.packageName == predicate.packageName).truth()
            UiPredicate.ScreenUnlocked -> Truth.TRUE
            is UiPredicate.ForTarget -> evaluateTarget(predicate)
            is UiPredicate.RegionStable -> Truth.UNKNOWN
        }
        if (result == Truth.FALSE) return Truth.FALSE
        if (result == Truth.UNKNOWN) unknown = true
    }
    return if (unknown) Truth.UNKNOWN else Truth.TRUE
}

private fun ScreenSnapshot.evaluateTarget(predicate: UiPredicate.ForTarget): Truth =
    when (val matched = NodeSelector.resolve(this, predicate.target)) {
        is UiResult.Available -> {
            val node = matched.value.node
            when (predicate) {
                is UiPredicate.TargetPresent -> Truth.TRUE
                is UiPredicate.TargetAbsent -> Truth.FALSE
                is UiPredicate.TargetEnabled -> node.enabled.truth()
                is UiPredicate.TextEquals -> node.text?.let { (it == predicate.value).truth() } ?: Truth.UNKNOWN
                is UiPredicate.CheckedEquals -> node.checked?.let { (it == predicate.value).truth() } ?: Truth.UNKNOWN
            }
        }
        is UiResult.Failed -> if (matched.reason == UiFailure.NOT_FOUND && matched.candidateCount == 0) {
            when (predicate) {
                is UiPredicate.TargetPresent -> Truth.FALSE
                is UiPredicate.TargetAbsent -> Truth.TRUE
                else -> Truth.UNKNOWN
            }
        } else Truth.UNKNOWN
    }

private fun Boolean.truth() = if (this) Truth.TRUE else Truth.FALSE
internal fun UiPredicate.targetPackage(): String? = when (this) {
    is UiPredicate.AppForeground -> packageName
    is UiPredicate.ForTarget -> target.primary.packageName
    is UiPredicate.RegionStable -> packageName
    UiPredicate.ScreenUnlocked -> null
}

internal fun UiResult<ScreenSnapshot>.evaluate(predicates: List<UiPredicate>, app: String): Truth = when (this) {
    is UiResult.Available -> value.evaluate(predicates, app)
    is UiResult.Failed -> if (reason == UiFailure.SCREEN_LOCKED && UiPredicate.ScreenUnlocked in predicates) {
        Truth.FALSE
    } else {
        Truth.UNKNOWN
    }
}

/** Requires a continuous interval of definite matching samples. */
internal suspend fun awaitStableTruth(
    expected: Truth,
    stableMs: Long,
    timeSource: TimeSource,
    sampleIntervalMs: Long = 100,
    sample: suspend () -> Truth,
) {
    var matchedSince: TimeMark? = null
    while (true) {
        if (sample() == expected) {
            val since = matchedSince ?: timeSource.markNow().also { matchedSince = it }
            if (since.elapsedNow().inWholeMilliseconds >= stableMs) return
        } else {
            matchedSince = null
        }
        delay(sampleIntervalMs)
    }
}
