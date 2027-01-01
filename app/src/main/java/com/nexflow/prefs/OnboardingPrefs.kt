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
package com.nexflow.prefs

import android.content.Context
import androidx.core.content.edit

/** Tracks whether the first-run onboarding has been completed. */
object OnboardingPrefs {
    private const val PREFS_NAME = "nexflow_settings"
    private const val KEY_ONBOARDING_DONE = "onboarding_completed"
    private const val KEY_RECORDING_EXPLAINED = "recording_explained"

    /** Whether what recording keeps and misses has been read once; see RecordingIntroDialog. */
    fun isRecordingExplained(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_RECORDING_EXPLAINED, false)

    fun setRecordingExplained(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit { putBoolean(KEY_RECORDING_EXPLAINED, true) }
    }

    fun isCompleted(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ONBOARDING_DONE, false)

    fun setCompleted(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit {
                putBoolean(KEY_ONBOARDING_DONE, true)
            }
    }
}
