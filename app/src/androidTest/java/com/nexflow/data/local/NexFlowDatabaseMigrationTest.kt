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

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.store.StoreInstaller
import com.nexflow.data.store.StoreUpdater
import com.nexflow.data.toFlowJson
import com.nexflow.trigger.OnceTrigger
import com.nexflow.ui.ai.AiConversationStore
import com.nexflow.ui.ai.ChatMessage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Exercises every schema migration against the JSON schemas exported to app/schemas.
 *
 * This is the only automated check that a NexFlow update installed over an existing
 * install still opens: [com.nexflow.di.DatabaseModule] builds the database *without*
 * fallbackToDestructiveMigration, so a migration Room cannot apply is not a silent data
 * wipe — it throws on first access and the app is dead on arrival for every existing user.
 *
 * All but the last are an [androidx.room.AutoMigration], which is exactly why they
 * need covering: nobody hand-writes the SQL, so nobody reviews it either. Room only
 * generates one when the schema delta is expressible without instructions (adding a column,
 * adding a table). The moment a change needs a @DeleteColumn/@RenameColumn/@RenameTable spec
 * — or a real Migration — and it is missing, that failure surfaces here rather than on a
 * user's phone.
 *
 * MigrationTestHelper reads the schemas from androidTest assets; the Room Gradle plugin's
 * schemaDirectory("$projectDir/schemas") in app/build.gradle.kts puts them there.
 */
@RunWith(AndroidJUnit4::class)
class NexFlowDatabaseMigrationTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    // Passing the database class (rather than an assets-folder string) is what lets the helper
    // resolve the generated AutoMigrations — the String overload cannot test them at all.
    @get:Rule
    val helper = MigrationTestHelper(instrumentation, NexFlowDatabase::class.java)

    @Test
    fun migrate1To2_addsIconColumnsAndKeepsFlows() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.insertV1Flow(id = "flow-a", name = "Morning routine")
        }

        // No Migration arguments: the AutoMigration generated for 1 -> 2 must cover this on its own.
        val db = helper.runMigrationsAndValidate(TEST_DB, 2, true)

        db.query("SELECT name, icon, icon_color FROM flows WHERE id = 'flow-a'").use { c ->
            assertEquals("the v1 row must survive the migration", 1, c.count)
            c.moveToFirst()
            assertEquals("Morning routine", c.getString(0))
            // v2 adds both columns as nullable with no default, so existing rows read back null.
            assertNull("icon must be null for a row created before v2", c.getString(1))
            assertNull("icon_color must be null for a row created before v2", c.getString(2))
        }
    }

    @Test
    fun migrate2To3_addsGlobalVariablesTable() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            // v2 already has the icon columns, so set them here — a row carrying real v2 data
            // is what the next migration has to preserve.
            db.insertV1Flow(id = "flow-b", name = "Battery saver")
            db.execSQL("UPDATE flows SET icon = 'Bolt', icon_color = '#FF9800' WHERE id = 'flow-b'")
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 3, true)

        db.query("SELECT icon, icon_color FROM flows WHERE id = 'flow-b'").use { c ->
            c.moveToFirst()
            assertEquals("Bolt", c.getString(0))
            assertEquals("#FF9800", c.getString(1))
        }

        // The new table must exist and be writable — validate() only compares the schema.
        db.execSQL(
            "INSERT INTO global_variables (name, type, default_value, current_value) " +
                "VALUES ('counter', 'NUMBER', '0', '3')",
        )
        db.query("SELECT current_value FROM global_variables WHERE name = 'counter'").use { c ->
            c.moveToFirst()
            assertEquals("3", c.getString(0))
        }
    }

    @Test
    fun migrate3To4_addsAiConversationsTable() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            db.insertV1Flow(id = "flow-d", name = "Home wifi")
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 4, true)

        db.execSQL(
            "INSERT INTO ai_conversations " +
                "(flow_id, messages_json, history_json, saved_flow_id, tokens_used, updated_at) " +
                "VALUES ('flow-d', '[]', '[]', NULL, 0, 1)",
        )
        db.query("SELECT COUNT(*) FROM ai_conversations").use { c ->
            c.moveToFirst()
            assertEquals(1, c.getInt(0))
        }
    }

    @Test
    fun migrate4To5_addsExecutionStepsTableAndKeepsLogs() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            db.insertV1Flow(id = "flow-f", name = "Weather check")
            db.execSQL(
                "INSERT INTO execution_logs " +
                    "(id, flow_id, triggered_at, status, error_message, execution_duration_ms) " +
                    "VALUES ('log-2', 'flow-f', 1700000000000, 'FAIL', 'boom', 7)",
            )
        }

        val db = helper.runMigrationsAndValidate(TEST_DB, 5, true)

        // Runs recorded before v5 have no steps, and the detail screen must render that as
        // "this run predates step logging" rather than appearing to have executed nothing.
        db.query("SELECT COUNT(*) FROM execution_steps WHERE log_id = 'log-2'").use { c ->
            c.moveToFirst()
            assertEquals("a pre-v5 run must migrate to zero steps, not fail", 0, c.getInt(0))
        }

        db.execSQL(
            "INSERT INTO execution_steps " +
                "(log_id, seq, action_id, action_type, depth, iteration, status, " +
                "error_message, note, resolved_config, duration_ms) " +
                "VALUES ('log-2', 0, 'act-1', 'HTTP_REQUEST', 0, 0, 'FAIL', 'no url', NULL, NULL, 3)",
        )
        db.query("SELECT action_type FROM execution_steps WHERE log_id = 'log-2' AND seq = 0").use { c ->
            c.moveToFirst()
            assertEquals("HTTP_REQUEST", c.getString(0))
        }

        // The cascade is what keeps this table bounded — LogPrunerWorker only deletes parent logs,
        // so a cascade that is declared but not enforced leaks a row per step, forever.
        db.execSQL("PRAGMA foreign_keys = ON")
        db.execSQL("DELETE FROM execution_logs WHERE id = 'log-2'")
        db.query("SELECT COUNT(*) FROM execution_steps").use { c ->
            c.moveToFirst()
            assertEquals("steps must be deleted with the run they belong to", 0, c.getInt(0))
        }
    }

    @Test
    fun migrate5To6_keepsExistingFlowsAndLogs() {
        helper.createDatabase(TEST_DB, 5).use { db ->
            db.insertV1Flow(id = "flow-g", name = "Existing Flow")
            db.execSQL(
                "INSERT INTO execution_logs " +
                    "(id, flow_id, triggered_at, status, error_message, execution_duration_ms) " +
                    "VALUES ('log-3', 'flow-g', 1700000000000, 'SUCCESS', NULL, 9)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 6, true).use { db ->
            db.query("SELECT name, schema_version, enabled, metadata_json FROM flows WHERE id = 'flow-g'").use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals("Existing Flow", c.getString(0))
                assertEquals(1, c.getInt(1))
                assertEquals(1, c.getInt(2))
                assertNull(c.getString(3))
            }
            db.query("SELECT execution_duration_ms FROM execution_logs WHERE id = 'log-3'").use { c ->
                assertEquals(1, c.count)
                c.moveToFirst()
                assertEquals(9, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate6To7_addsJournalWithoutChangingFlows() {
        helper.createDatabase(TEST_DB, 6).use { db ->
            db.insertV1Flow(id = "flow-journal", name = "Saved before journal")
        }
        helper.runMigrationsAndValidate(TEST_DB, 7, true).use { db ->
            db.query("SELECT name FROM flows WHERE id = 'flow-journal'").use { c ->
                c.moveToFirst()
                assertEquals("Saved before journal", c.getString(0))
            }
            db.query("SELECT count(*) FROM run_journal").use { c ->
                c.moveToFirst()
                assertEquals(0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate7To8_addsStoreInstallsThatFollowTheirFlow() {
        helper.createDatabase(TEST_DB, 7).use { db ->
            db.insertV1Flow(id = "flow-store", name = "Saved before the store")
        }
        helper.runMigrationsAndValidate(TEST_DB, 8, true).use { db ->
            db.query("SELECT name FROM flows WHERE id = 'flow-store'").use { c ->
                c.moveToFirst()
                assertEquals("Saved before the store", c.getString(0))
            }
            db.execSQL(
                "INSERT INTO store_installs " +
                    "(flow_id, slug, install_seq, version, setup_values, content_fingerprint, " +
                    "previous_flow_json, installed_at, revoked_handled) " +
                    "VALUES ('flow-store', 'bedtime-quiet', 1, 2, '{}', 'abc', NULL, 1, 0)",
            )
            // The install record describes one flow; deleting the flow must not leave it behind,
            // or the store would keep showing the flow as installed.
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL("DELETE FROM flows WHERE id = 'flow-store'")
            db.query("SELECT count(*) FROM store_installs").use { c ->
                c.moveToFirst()
                assertEquals("an install record must be deleted with its flow", 0, c.getInt(0))
            }
        }
    }

    @Test
    fun migrate8To9_keepsStoreInstallsAndAddsSetupTargets() {
        helper.createDatabase(TEST_DB, 8).use { db ->
            db.insertV1Flow(id = "flow-store", name = "Installed on 1.9.0")
            db.execSQL(
                "INSERT INTO store_installs " +
                    "(flow_id, slug, install_seq, version, setup_values, secret_ids, content_fingerprint, " +
                    "previous_flow_json, installed_at, revoked_handled) " +
                    "VALUES ('flow-store', 'bedtime-quiet', 1, 2, '{}', '[]', 'abc', NULL, 1, 0)",
            )
        }
        helper.runMigrationsAndValidate(TEST_DB, 9, true).use { db ->
            db.query("SELECT version, setup_targets FROM store_installs WHERE flow_id = 'flow-store'").use { c ->
                c.moveToFirst()
                assertEquals(2, c.getInt(0))
                assertTrue("an install from before the column existed has unknown targets, not none", c.isNull(1))
            }
        }
    }

    /**
     * 2.0 reads only schema 2, so everything a 1.x install holds has to be rewritten in place. The
     * result is read back through the app's own repository, the way the app will.
     */
    @Test
    fun migrate9To10_turnsStoredFlowsIntoSchema2AndKeepsWhatTheyDo() = runBlocking {
        // The flow as 1.x hands it out, which is what the store hashed at install.
        val installed = legacyFlow(
            id = "flow-old",
            triggers = listOf(TriggerJson("t1", "TIME", strings("time" to "08:00", "days" to ""))),
            actions = listOf(
                ActionJson("a1", "SIMULATE_TAP", strings("x" to "100", "y" to "200"), 0, true),
                ActionJson("a2", "SIMULATE_SWIPE", strings("x1" to "1", "y1" to "2", "x2" to "3", "y2" to "4"), 1, true),
                ActionJson("a3", "HTTP_REQUEST", strings("url" to "https://example.org/mine", "method" to "GET"), 2, true),
                ActionJson("a4", "SET_VARIABLE", strings("name" to "count", "value" to "1"), 3, false),
            ),
        ).copy(variables = listOf(VariableJson("count", "INTEGER", JsonPrimitive(""))))
        val urlField = SetupField.Target("action", "a3", "url")
        val oldHash = StoreInstaller.fingerprintOf(installed, listOf(urlField))
        val snapshot = StoreUpdater.Snapshot(
            version = 1,
            flow = installed,
            setupValues = mapOf("url" to "https://example.org/mine"),
            secretIds = "[]",
            fingerprint = oldHash,
        )
        val json = Json { encodeDefaults = true }

        helper.createDatabase(TEST_DB, 9).use { db ->
            // Armed for one moment: the stored row remembers it, the flow handed out does not.
            val storedTriggers = listOf(
                TriggerJson("t1", "TIME", strings("time" to "08:00", "days" to "", OnceTrigger.KEY_AT to "1900000000000")),
            )
            db.insertStoredFlow(installed.copy(triggers = storedTriggers))
            db.insertStoredFlow(installed.copy(id = "flow-edited"))
            db.insertV1Flow(id = "flow-broken", name = "Broken")
            db.execSQL("UPDATE flows SET actions = 'not json' WHERE id = 'flow-broken'")
            // 1.9.0 recorded no setup targets.
            for ((flowId, hash) in listOf("flow-old" to oldHash, "flow-edited" to "changed-since")) {
                db.execSQL(
                    "INSERT INTO store_installs (flow_id, slug, install_seq, version, setup_values, secret_ids, " +
                        "content_fingerprint, previous_flow_json, installed_at, revoked_handled) " +
                        "VALUES (?, 'slug', 1, 2, ?, '[]', ?, ?, 1, 0)",
                    arrayOf<Any>(
                        flowId,
                        """{"url":"https://example.org/mine"}""",
                        hash,
                        StoreJson.json.encodeToString(StoreUpdater.Snapshot.serializer(), snapshot),
                    ),
                )
            }
            db.execSQL(
                "INSERT INTO ai_conversations (flow_id, messages_json, history_json, saved_flow_id, tokens_used, " +
                    "updated_at) VALUES ('flow-old', ?, '[]', NULL, 0, 1)",
                arrayOf<Any>(
                    json.encodeToString(
                        ListSerializer(ChatMessage.serializer()),
                        listOf(ChatMessage.UserText("hi"), ChatMessage.FlowPreview(installed)),
                    ),
                ),
            )
            db.execSQL(
                "INSERT INTO execution_logs (id, flow_id, triggered_at, status, error_message, execution_duration_ms) " +
                    "VALUES ('log', 'flow-old', 1, 'FAIL', ?, 1)",
                arrayOf<Any>(LogText.of("needs_accessibility", "SIMULATE_TAP")),
            )
            db.execSQL(
                "INSERT INTO execution_steps (log_id, seq, action_id, action_type, depth, iteration, status, " +
                    "error_message, note, resolved_config, duration_ms) " +
                    "VALUES ('log', 0, 'a2', 'SIMULATE_SWIPE', 0, 0, 'SUCCESS', NULL, NULL, NULL, 3)",
            )
        }

        var converted = 0
        helper.runMigrationsAndValidate(TEST_DB, 10, true, LegacyFlowMigration { converted = it }).close()
        assertEquals("the unreadable row is not counted", 2, converted)

        val db = Room.databaseBuilder(instrumentation.targetContext, NexFlowDatabase::class.java, TEST_DB)
            .addMigrations(LegacyFlowMigration(), RetiredFieldMigration { 15 })
            .build()
        try {
            val flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
            val flow = requireNotNull(flows.getById("flow-old"))
            assertEquals(2, flow.schemaVersion)
            assertTrue("a flow that was on stays on", flow.enabled)
            assertEquals(1700000000000, flow.updatedAt)
            assertEquals(
                listOf(ActionType.UI_TAP, ActionType.UI_GESTURE, ActionType.HTTP_REQUEST, ActionType.SET_VARIABLE),
                flow.actions.map { it.type },
            )
            assertEquals("100", flow.actions[0].config["x"])
            assertEquals("count", flow.actions[3].config["variable_name"])
            assertEquals("1900000000000", flow.triggers.single().config[OnceTrigger.KEY_AT])
            assertEquals(VariableType.STRING, flow.variables.single().type)
            assertNull("a row that cannot be read is left alone", flows.getById("flow-broken"))

            val installs = db.storeInstallDao()
            val install = requireNotNull(installs.find("flow-old"))
            val targets = StoreJson.json.decodeFromString(StoreInstaller.TARGETS, requireNotNull(install.setupTargets))
            assertEquals(listOf(urlField), targets)
            assertEquals(
                "an untouched store flow must still read as untouched",
                install.contentFingerprint,
                StoreInstaller.fingerprintOf(flow.toFlowJson(), targets),
            )
            assertEquals("changed-since", installs.find("flow-edited")?.contentFingerprint)

            val restored = StoreUpdater(flows, GlobalVariableRepositoryImpl(db.globalVariableDao()), installs)
                .restore("flow-old")
            assertEquals(StoreUpdater.RestoreResult.Restored("flow-old", 1), restored)
            val after = requireNotNull(flows.getById("flow-old"))
            assertEquals(
                requireNotNull(installs.find("flow-old")).contentFingerprint,
                StoreInstaller.fingerprintOf(after.toFlowJson(), targets),
            )

            val conversation = requireNotNull(AiConversationStore(db.aiConversationDao()).load("flow-old"))
            val preview = conversation.messages.filterIsInstance<ChatMessage.FlowPreview>().single()
            assertEquals(2, preview.flow.schemaVersion)
            assertEquals("UI_TAP", preview.flow.actions.first().type)

            db.openHelper.readableDatabase.query(
                "SELECT s.action_type, l.error_message FROM execution_steps s JOIN execution_logs l ON l.id = s.log_id",
            ).use { c ->
                c.moveToFirst()
                assertEquals("UI_GESTURE", c.getString(0))
                assertEquals(LogText.of("needs_accessibility", "UI_TAP"), c.getString(1))
            }
        } finally {
            db.close()
        }
    }

    /** 9 to 10 keeps fields it does not know; 10 to 11 rewrites the ones early releases wrote. */
    @Test
    fun migrate10To11_replacesFieldsSchema2DoesNotHave() {
        helper.createDatabase(TEST_DB, 10).use { db ->
            db.insertV1Flow(id = "flow-volume", name = "Work")
            db.execSQL(
                "UPDATE flows SET schema_version = 2, actions = ? WHERE id = 'flow-volume'",
                arrayOf<Any>(
                    Json.encodeToString(
                        listOf(
                            ActionJson("a1", "VOLUME_ADJUST", strings("stream" to "MEDIA", "level" to "5"), 0, true),
                            ActionJson("a2", "DELAY", strings("duration_ms" to "500"), 1, true),
                        ),
                    ),
                ),
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 11, true, RetiredFieldMigration { 30 }).use { db ->
            db.query("SELECT actions FROM flows WHERE id = 'flow-volume'").use { c ->
                c.moveToFirst()
                val actions = Json.decodeFromString<List<ActionJson>>(c.getString(0))
                assertEquals(setOf("stream", "volume_percent"), actions[0].config.keys)
                assertEquals(JsonPrimitive(17), actions[0].config["volume_percent"])
                assertEquals(JsonPrimitive(500), actions[1].config["duration_value"])
            }
        }
    }

    private fun strings(vararg fields: Pair<String, String>) =
        JsonObject(fields.associate { (key, value) -> key to JsonPrimitive(value) })

    private fun legacyFlow(id: String, triggers: List<TriggerJson>, actions: List<ActionJson>) = FlowJson(
        schemaVersion = 1,
        id = id,
        name = "Old flow",
        description = "",
        tags = emptyList(),
        enabled = true,
        createdAt = "2023-11-14T22:13:20Z",
        updatedAt = "2023-11-14T22:13:20Z",
        triggers = triggers,
        triggerLogic = "ANY",
        conditions = emptyList(),
        actions = actions,
        variables = emptyList(),
    )

    private fun SupportSQLiteDatabase.insertStoredFlow(flow: FlowJson) {
        insertV1Flow(id = flow.id, name = flow.name)
        execSQL(
            "UPDATE flows SET triggers = ?, actions = ?, variables = ? WHERE id = ?",
            arrayOf<Any>(
                Json.encodeToString(flow.triggers),
                Json.encodeToString(flow.actions),
                Json.encodeToString(flow.variables),
                flow.id,
            ),
        )
    }

    /**
     * The upgrade path an actual user takes: 1.0 installed, every later release applied in one
     * go. Chained AutoMigrations can validate individually and still break in sequence.
     */
    @Test
    fun migrateAllFrom1ToLatest_preservesUserData() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            db.insertV1Flow(id = "flow-e", name = "Work mode")
            db.execSQL(
                "INSERT INTO variables (id, flow_id, name, type, default_value, current_value) " +
                    "VALUES ('var-1', 'flow-e', 'threshold', 'NUMBER', '20', '15')",
            )
            db.execSQL(
                "INSERT INTO execution_logs " +
                    "(id, flow_id, triggered_at, status, error_message, execution_duration_ms) " +
                    "VALUES ('log-1', 'flow-e', 1700000000000, 'SUCCESS', NULL, 42)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, LATEST_VERSION, true, LegacyFlowMigration(), RetiredFieldMigration { 15 }).close()

        // Reopen through the real builder — this is the code path DatabaseModule uses, and it
        // makes Room compare the migrated database's identity hash against the latest schema. A hash
        // mismatch here means the AutoMigrations produced something that only *looks* right.
        val db = Room.databaseBuilder(
            instrumentation.targetContext,
            NexFlowDatabase::class.java,
            TEST_DB,
        ).addMigrations(LegacyFlowMigration(), RetiredFieldMigration { 15 }).build()

        try {
            db.openHelper.readableDatabase
                .query("SELECT name FROM flows WHERE id = 'flow-e'").use { c ->
                    c.moveToFirst()
                    assertEquals("Work mode", c.getString(0))
                }
            db.openHelper.readableDatabase
                .query("SELECT current_value FROM variables WHERE id = 'var-1'").use { c ->
                    c.moveToFirst()
                    assertEquals("a flow's variable state must survive the upgrade chain", "15", c.getString(0))
                }
            db.openHelper.readableDatabase
                .query("SELECT execution_duration_ms FROM execution_logs WHERE id = 'log-1'").use { c ->
                    c.moveToFirst()
                    assertEquals(42, c.getInt(0))
                }
        } finally {
            db.close()
        }
    }

    /**
     * A fresh install must land on the same schema as an upgraded one. Room derives the
     * identity hash from the entity classes, so this fails if the latest schema's exported JSON has
     * drifted from the @Entity definitions — the situation where a developer changed an
     * entity and bumped the version but never regenerated the schema file.
     */
    @Test
    fun freshInstallOpensAtLatestSchema() {
        instrumentation.targetContext.deleteDatabase(TEST_DB)
        val db = Room.databaseBuilder(
            instrumentation.targetContext,
            NexFlowDatabase::class.java,
            TEST_DB,
        ).build()
        try {
            assertEquals(LATEST_VERSION, db.openHelper.readableDatabase.version)
        } finally {
            db.close()
        }
    }

    private fun SupportSQLiteDatabase.insertV1Flow(id: String, name: String) {
        execSQL(
            """
            INSERT INTO flows (
                id, schema_version, name, description, author, tags, enabled,
                created_at, updated_at, triggers, trigger_logic, conditions, actions, variables
            ) VALUES (
                '$id', 1, '$name', '', NULL, '[]', 1,
                1700000000000, 1700000000000, '[]', 'ANY', '[]', '[]', '[]'
            )
            """.trimIndent(),
        )
    }

    private companion object {
        const val TEST_DB = "nexflow-migration-test.db"
        const val LATEST_VERSION = 11
    }
}
