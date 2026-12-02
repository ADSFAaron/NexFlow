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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class TemplateCandidatesTest {
    private val left = UiBounds(0, 0, 32, 32)
    private val right = UiBounds(50, 0, 82, 32)
    private val overlapping = UiBounds(2, 2, 36, 36)

    @Test
    fun `overlapping scales count once but two comparable positions are ambiguous`() {
        val matches = listOf(TemplateCandidate(left, 0.98), TemplateCandidate(overlapping, 0.97))
        assertEquals(UiResult.Available(left), resolveTemplateCandidates(matches, 0.90, 0.05, null))
        assertEquals(UiResult.Failed(UiFailure.AMBIGUOUS, 2),
            resolveTemplateCandidates(matches + TemplateCandidate(right, 0.96), 0.90, 0.05, null))
    }

    @Test
    fun `threshold and requested occurrence distinguish absence from an out of range selection`() {
        val matches = listOf(TemplateCandidate(right, 0.98), TemplateCandidate(left, 0.93))
        assertEquals(UiResult.Failed(UiFailure.NOT_FOUND, 0), resolveTemplateCandidates(matches, 0.99, 0.05, null))
        assertEquals(UiResult.Available(left), resolveTemplateCandidates(matches, 0.90, 0.05, 0))
        assertEquals(UiResult.Available(right), resolveTemplateCandidates(matches, 0.90, 0.05, 1))
        assertEquals(UiResult.Failed(UiFailure.NOT_FOUND, 2), resolveTemplateCandidates(matches, 0.90, 0.05, 2))
    }
}
