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

data class TemplateCandidate(val bounds: UiBounds, val score: Double)

/** Collapse overlapping peaks from different scales before evaluating uniqueness. */
fun resolveTemplateCandidates(
    matches: List<TemplateCandidate>, threshold: Double, minScoreGap: Double, occurrence: Int?,
): UiResult<UiBounds> {
    val distinct = mutableListOf<TemplateCandidate>()
    for (match in matches.sortedByDescending { it.score }) {
        if (distinct.none { it.bounds.overlapFraction(match.bounds) >= 0.30 }) distinct += match
    }
    val best = distinct.firstOrNull()?.takeIf { it.score >= threshold }
        ?: return UiResult.Failed(UiFailure.NOT_FOUND, 0)
    if (occurrence != null) {
        val qualifying = distinct.filter { it.score >= threshold }.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))
        return qualifying.getOrNull(occurrence)?.let { UiResult.Available(it.bounds) }
            ?: UiResult.Failed(UiFailure.NOT_FOUND, qualifying.size)
    }
    val second = distinct.getOrNull(1)
    if (second != null && best.score - second.score <= minScoreGap) return UiResult.Failed(UiFailure.AMBIGUOUS, 2)
    return UiResult.Available(best.bounds)
}

private fun UiBounds.overlapFraction(other: UiBounds): Double {
    val width = (minOf(right, other.right) - maxOf(left, other.left)).coerceAtLeast(0)
    val height = (minOf(bottom, other.bottom) - maxOf(top, other.top)).coerceAtLeast(0)
    val overlap = width.toLong() * height
    val area = (right - left).toLong() * (bottom - top)
    val otherArea = (other.right - other.left).toLong() * (other.bottom - other.top)
    return overlap.toDouble() / (area + otherArea - overlap)
}
