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
package com.nexflow.data.local

import android.util.Log
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.LegacyFlowUpgrade
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Rewrites the step fields schema 2 does not have ([LegacyFlowUpgrade.replaceRetiredFields]).
 * [LegacyFlowMigration] keeps every field it does not know, so without this a volume or delay step
 * written by an early release stays in a shape the app no longer reads or restores from a backup.
 *
 * Like that migration, no single row may make this throw.
 */
internal class RetiredFieldMigration(private val volumeMax: (stream: String?) -> Int) : Migration(10, 11) {

    override fun migrate(db: SupportSQLiteDatabase) {
        val rows = db.query("SELECT id, actions FROM flows WHERE schema_version = 2").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0) to cursor.getString(1)) }
        }
        for ((id, stored) in rows) {
            try {
                val actions = Json.decodeFromString<List<ActionJson>>(stored)
                val replaced = actions.map { LegacyFlowUpgrade.replaceRetiredFields(it, volumeMax) }
                if (replaced == actions) continue
                db.execSQL("UPDATE flows SET actions = ? WHERE id = ?", arrayOf<Any>(Json.encodeToString(replaced), id))
            } catch (error: Exception) {
                Log.w("RetiredFieldMigration", "Left flow $id as it was (${error.javaClass.simpleName})")
            }
        }
    }
}
