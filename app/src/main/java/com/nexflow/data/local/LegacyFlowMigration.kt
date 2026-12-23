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
import com.nexflow.core.flowschema.ConditionJson
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.LegacyFlowUpgrade
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.data.store.StoreInstaller
import com.nexflow.data.store.StoreUpdater
import com.nexflow.trigger.OnceTrigger
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonPrimitive

/**
 * 1.x to 2.0: every stored flow becomes schema 2 ([LegacyFlowUpgrade]), together with what else
 * holds a copy of one: the store's install record and its "restore" snapshot, proposals in AI
 * conversations, and the step types in the run history.
 *
 * Rows are edited in place, so ids, on/off and timestamps stay, and with them shortcuts, widgets,
 * NFC tags and alarms. Going through the domain model would not do: it switches flows off and drops
 * the moment a one-time trigger was armed for.
 *
 * No single row may make this throw: a failed migration keeps the app from opening at all. A row
 * that cannot be read is left as it was, which the app already handles by not listing it.
 */
internal class LegacyFlowMigration(private val onUpgraded: (flows: Int) -> Unit = {}) : Migration(9, 10) {

    override fun migrate(db: SupportSQLiteDatabase) {
        var upgraded = 0
        for (id in db.strings("SELECT id FROM flows WHERE schema_version = 1")) {
            attempt("flow $id") { if (upgradeFlow(db, id)) upgraded++ }
        }
        for (id in db.strings("SELECT flow_id FROM store_installs WHERE previous_flow_json IS NOT NULL")) {
            attempt("snapshot of $id") { upgradeSnapshot(db, id) }
        }
        for (id in db.strings("SELECT flow_id FROM ai_conversations")) {
            attempt("conversation of $id") { upgradeConversation(db, id) }
        }
        renameRunHistory(db)
        if (upgraded > 0) onUpgraded(upgraded)
    }

    /** True once the row holds the new format. */
    private fun upgradeFlow(db: SupportSQLiteDatabase, id: String): Boolean {
        val old = db.query(
            "SELECT name, description, author, icon, icon_color, tags, enabled, triggers, trigger_logic, " +
                "conditions, actions, variables, metadata_json FROM flows WHERE id = ?",
            arrayOf<Any>(id),
        ).use { row ->
            if (!row.moveToFirst() || !row.isNull(12)) return false
            FlowJson(
                schemaVersion = 1,
                id = id,
                name = row.getString(0),
                description = row.getString(1),
                author = row.getString(2),
                icon = row.getString(3),
                iconColor = row.getString(4),
                tags = runCatching { Json.decodeFromString<List<String>>(row.getString(5)) }.getOrDefault(emptyList()),
                enabled = row.getInt(6) != 0,
                createdAt = "",
                updatedAt = "",
                triggers = Json.decodeFromString<List<TriggerJson>>(row.getString(7)),
                triggerLogic = row.getString(8),
                conditions = Json.decodeFromString<List<ConditionJson>>(row.getString(9)),
                actions = Json.decodeFromString<List<ActionJson>>(row.getString(10)),
                variables = Json.decodeFromString<List<VariableJson>>(row.getString(11)),
            )
        }
        val new = LegacyFlowUpgrade.upgrade(old)
        if (new.schemaVersion != 2) return false
        db.execSQL(
            "UPDATE flows SET schema_version = 2, triggers = ?, conditions = ?, actions = ?, variables = ?, " +
                "metadata_json = ? WHERE id = ?",
            arrayOf<Any>(
                Json.encodeToString(new.triggers),
                Json.encodeToString(new.conditions),
                Json.encodeToString(new.actions),
                Json.encodeToString(new.variables),
                Json.encodeToString(FlowMetadata(requireNotNull(new.requirements), requireNotNull(new.execution))),
                id,
            ),
        )
        attempt("install record of $id") { rehashInstall(db, id, old, new) }
        return true
    }

    /**
     * The store tells an untouched flow from a changed one by a hash of it, which the new format
     * changes. A copy that matched before gets the new hash; a changed one keeps the old hash and
     * so still reads as changed.
     */
    private fun rehashInstall(db: SupportSQLiteDatabase, id: String, old: FlowJson, new: FlowJson) {
        val (setupValues, setupTargets, fingerprint) = db.query(
            "SELECT setup_values, setup_targets, content_fingerprint FROM store_installs WHERE flow_id = ?",
            arrayOf<Any>(id),
        ).use { row ->
            if (!row.moveToFirst()) return
            Triple(row.getString(0), if (row.isNull(1)) null else row.getString(1), row.getString(2))
        }
        val before = old.asStored()
        val answers = runCatching {
            StoreJson.json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), setupValues)
        }.getOrDefault(emptyMap())
        val targets = targetsFor(setupTargets, before, answers.values)
        if (StoreInstaller.fingerprintOf(before, targets) != fingerprint) return
        db.execSQL(
            "UPDATE store_installs SET content_fingerprint = ?, setup_targets = ? WHERE flow_id = ?",
            arrayOf<Any>(
                StoreInstaller.fingerprintOf(new.asStored(), targets),
                StoreJson.json.encodeToString(StoreInstaller.TARGETS, targets),
                id,
            ),
        )
    }

    private fun upgradeSnapshot(db: SupportSQLiteDatabase, id: String) {
        val stored = db.strings("SELECT previous_flow_json FROM store_installs WHERE flow_id = ?", id).single()
        val snapshot = StoreJson.json.decodeFromString(StoreUpdater.Snapshot.serializer(), stored)
        val upgraded = LegacyFlowUpgrade.upgrade(snapshot.flow)
        if (upgraded == snapshot.flow) return
        val targets = targetsFor(snapshot.setupTargets, snapshot.flow, snapshot.setupValues.values)
        val untouched = StoreInstaller.fingerprintOf(snapshot.flow, targets) == snapshot.fingerprint
        val result = snapshot.copy(
            flow = upgraded,
            fingerprint = if (untouched) StoreInstaller.fingerprintOf(upgraded, targets) else snapshot.fingerprint,
            setupTargets = if (untouched) StoreJson.json.encodeToString(StoreInstaller.TARGETS, targets)
            else snapshot.setupTargets,
        )
        db.execSQL(
            "UPDATE store_installs SET previous_flow_json = ? WHERE flow_id = ?",
            arrayOf<Any>(StoreJson.json.encodeToString(StoreUpdater.Snapshot.serializer(), result), id),
        )
    }

    /**
     * The fields the user was asked to fill in. 1.9.0 did not record them, so they are guessed as
     * every field holding one of the answers; the caller checks the guess against the old hash,
     * which only the right fields reproduce.
     */
    private fun targetsFor(recorded: String?, flow: FlowJson, answers: Collection<String>): List<SetupField.Target> {
        if (recorded != null) return StoreJson.json.decodeFromString(StoreInstaller.TARGETS, recorded)
        val values = answers.mapNotNullTo(HashSet()) { it.trim().ifEmpty { null } }
        fun matches(kind: String, item: String, config: JsonObject) = config.mapNotNull { (key, value) ->
            SetupField.Target(kind, item, key).takeIf { (value as? JsonPrimitive)?.content in values }
        }
        return flow.triggers.flatMap { matches("trigger", it.id, it.config) } +
            flow.conditions.flatMap { matches("condition", it.id, it.config) } +
            flow.actions.flatMap { matches("action", it.id, it.config) }
    }

    /** A row as the repository hands it out, which is what the store hashes. */
    private fun FlowJson.asStored(): FlowJson = copy(
        triggers = triggers.map {
            if (it.type == "TIME") it.copy(config = JsonObject(it.config - OnceTrigger.KEY_AT)) else it
        },
        variables = if (schemaVersion != 1) variables else variables.map {
            it.copy(defaultValue = JsonPrimitive(it.defaultValue.jsonPrimitive.contentOrNull ?: it.defaultValue.toString()))
        },
    )

    /** A proposal not yet saved, or an old one the user may still save, must be one the app can store. */
    private fun upgradeConversation(db: SupportSQLiteDatabase, id: String) {
        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val stored = db.strings("SELECT messages_json FROM ai_conversations WHERE flow_id = ?", id).single()
        val messages = json.parseToJsonElement(stored) as JsonArray
        val upgraded = JsonArray(
            messages.map { message ->
                val flow = (message as? JsonObject)?.get("flow") as? JsonObject ?: return@map message
                runCatching {
                    val before = json.decodeFromJsonElement<FlowJson>(flow)
                    val after = LegacyFlowUpgrade.upgrade(before)
                    if (after == before) message
                    else JsonObject(message + ("flow" to json.encodeToJsonElement(after)))
                }.getOrDefault(message)
            },
        )
        if (upgraded == messages) return
        db.execSQL(
            "UPDATE ai_conversations SET messages_json = ? WHERE flow_id = ?",
            arrayOf<Any>(upgraded.toString(), id),
        )
    }

    /** Step types in the history, and those a failure message names, so both still read as words. */
    private fun renameRunHistory(db: SupportSQLiteDatabase) {
        for ((old, new) in LegacyFlowUpgrade.screenStepNames) {
            for (table in listOf("execution_steps", "run_journal_steps")) {
                db.execSQL("UPDATE $table SET action_type = ? WHERE action_type = ?", arrayOf<Any>(new, old))
            }
            for (table in listOf("execution_steps", "run_journal_steps", "execution_logs")) {
                db.execSQL(
                    "UPDATE $table SET error_message = replace(error_message, char(31) || ?, char(31) || ?) " +
                        "WHERE error_message LIKE char(1) || '%'",
                    arrayOf<Any>(old, new),
                )
            }
        }
    }

    private fun SupportSQLiteDatabase.strings(sql: String, vararg args: Any): List<String> =
        query(sql, arrayOf(*args)).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getString(0)) }
        }

    private inline fun attempt(what: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Exception) {
            Log.w(TAG, "Left $what as it was (${error.javaClass.simpleName})")
        }
    }

    private companion object {
        const val TAG = "LegacyFlowMigration"
    }
}
