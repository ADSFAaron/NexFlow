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

import android.content.Context
import androidx.core.content.edit

/** What the update check remembers between runs. Separate from the code so tests need no Android. */
interface UpdatePrefs {
    /** Automatic checking; on until the user turns it off. */
    var enabled: Boolean

    /** When the last successful check finished, in epoch millis; 0 for never. */
    var checkedAt: Long

    /** The ETag of the last answer, so an unchanged release costs a 304 instead of a body. */
    var etag: String?

    /** The newest version that answer named, already normalised (`1.9.2`). */
    var latestVersion: String?

    /** The update the user chose not to be told about. */
    var skipped: String?
}

class SharedUpdatePrefs(context: Context) : UpdatePrefs {
    private val prefs = context.getSharedPreferences("nexflow_update", Context.MODE_PRIVATE)

    override var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(value) = prefs.edit { putBoolean("enabled", value) }

    override var checkedAt: Long
        get() = prefs.getLong("checked_at", 0L)
        set(value) = prefs.edit { putLong("checked_at", value) }

    override var etag: String?
        get() = prefs.getString("etag", null)
        set(value) = prefs.edit { putString("etag", value) }

    override var latestVersion: String?
        get() = prefs.getString("latest_version", null)
        set(value) = prefs.edit { putString("latest_version", value) }

    override var skipped: String?
        get() = prefs.getString("skipped", null)
        set(value) = prefs.edit { putString("skipped", value) }
}
