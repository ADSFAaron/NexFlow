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
package com.nexflow.core.flowschema

import kotlinx.serialization.json.JsonObject

/**
 * A UI_TAP or UI_GESTURE at raw screen pixels: no app, no element, no check that the right screen
 * is showing. It is what 1.x called SIMULATE_TAP and SIMULATE_SWIPE and it behaves as those did.
 * Such a step is told apart from a guarded one by its coordinate keys, which may be blank but are
 * always written.
 */
object ScreenGestures {
    private const val DURATION = "duration"

    private val coordinates = mapOf(
        "UI_TAP" to listOf("x", "y"),
        "UI_GESTURE" to listOf("x1", "y1", "x2", "y2"),
    )

    fun matches(type: String, config: JsonObject): Boolean =
        coordinates[type]?.any { it in config } == true

    /** Every config key a screen step of [type] may have; empty for a type that has no such form. */
    fun keys(type: String): Set<String> =
        coordinates[type]?.let { it.toSet() + DURATION }.orEmpty()

    /** [fields] with every coordinate present, so the step stays a screen step however little was typed. */
    fun complete(type: String, fields: Map<String, String>): Map<String, String> =
        coordinates[type].orEmpty().associateWith { "" } + fields
}

/**
 * Whether a step finds something on screen before it acts. Only these need the screen to
 * themselves, a time limit and the pause and journal machinery around a run.
 */
fun isGuardedUiStep(type: String, config: JsonObject): Boolean =
    V2Actions.contains(type) && type != "TEXT_TRANSFORM" && !ScreenGestures.matches(type, config)
