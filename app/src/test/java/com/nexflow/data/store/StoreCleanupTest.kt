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
package com.nexflow.data.store

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.local.entity.FlowEntity
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.testing.decodeV1
import com.nexflow.testing.testMetadata
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What deleting a store flow offers to take with it, against the real Room tables — and the
 * install record's own lifetime: it has to live exactly as long as its flow, through edits and
 * deletion.
 */
@RunWith(AndroidJUnit4::class)
class StoreCleanupTest {
    private lateinit var db: NexFlowDatabase
    private lateinit var flows: FlowRepositoryImpl
    private lateinit var globals: GlobalVariableRepositoryImpl
    private lateinit var installer: StoreInstaller
    private lateinit var cleanup: StoreCleanup

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
        globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
        installer = StoreInstaller(flows, globals, db.storeInstallDao())
        cleanup = StoreCleanup(flows, globals, db.storeInstallDao())
    }

    @After
    fun tearDown() = db.close()

    private val meta = StoreJson.json.decodeFromString(
        StoreMeta.serializer(),
        """{"slug":"home-counter","version":1,"languages":{"en":{"title":"Home counter"}}}""",
    )

    private val flow = decodeV1(
        """
        {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"Home counter","description":"",
         "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
         "triggers":[],"trigger_logic":"ANY","conditions":[],
         "actions":[{"id":"a1","type":"SET_VARIABLE","config":{"variable_name":"g:count","value":"1"},"order":0,"enabled":true},
                    {"id":"a2","type":"SET_VARIABLE","config":{"variable_name":"g:count_total","value":"1"},"order":1,"enabled":true}],
         "variables":[],"global_variables":[{"name":"count","type":"INTEGER","default_value":"0"},{"name":"count_total","type":"INTEGER","default_value":"0"}]}
        """,
    ).getOrThrow()

    private suspend fun install() = (installer.install(meta, flow, emptyMap()) as StoreInstaller.Result.Installed).flowId

    private fun other(vararg text: String) = Flow(
        id = "other", schemaVersion = 2, name = "mine", description = "", author = null, tags = emptyList(),
        enabled = false, createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = text.mapIndexed { i, t -> Action("x$i", ActionType.NOTIFICATION, mapOf("message" to t), i, true) },
        variables = emptyList(),
        metadata = testMetadata,
    )

    @Test
    fun `the globals an install created are offered when nothing else uses them`() = runBlocking {
        val id = install()
        globals.save(com.nexflow.core.automation.model.GlobalVariable("mine", com.nexflow.core.automation.model.VariableType.STRING, "", ""))

        val owned = cleanup.ownedVariables(id).map { it.name }.toSet()

        assertEquals(setOf("store_home_counter__count", "store_home_counter__count_total"), owned)
    }

    @Test
    fun `a global another flow reads is not offered, and a longer name does not hide it`() = runBlocking {
        val id = install()
        flows.save(other("Visit {{g:store_home_counter__count_total}}"))

        val owned = cleanup.ownedVariables(id).map { it.name }

        assertEquals(listOf("store_home_counter__count"), owned)
    }

    @Test
    fun `a flow that did not come from the store offers nothing`() = runBlocking {
        flows.save(other("hi"))
        assertTrue(cleanup.ownedVariables("other").isEmpty())
    }

    @Test
    fun `deleting takes the variables, and undo brings back both them and the install record`() = runBlocking {
        val id = install()
        val owned = cleanup.ownedVariables(id)
        val record = cleanup.recordOf(id)!!
        val saved = flows.getById(id)!!

        flows.delete(id)
        cleanup.delete(owned)
        assertTrue(globals.currentValues().isEmpty())
        assertNull("the record goes with its flow", db.storeInstallDao().find(id))

        flows.save(saved)
        cleanup.restore(owned)
        cleanup.restoreRecord(record)

        assertEquals(2, globals.currentValues().size)
        assertNotNull(db.storeInstallDao().find(id))
    }

    // ---- the install record (StoreInstallDao) ----

    @Test
    fun `editing an installed flow keeps where it came from`() = runBlocking {
        db.flowDao().upsert(entity("f1", "Bedtime quiet"))
        db.storeInstallDao().upsert(installRecord("f1", "bedtime-quiet", seq = 1))

        // Every save of the flow goes through upsert; a delete-then-insert would cascade the record away.
        db.flowDao().upsert(entity("f1", "Bedtime quiet, edited"))

        assertNotNull(db.storeInstallDao().find("f1"))
    }

    @Test
    fun `deleting the flow deletes its install record`() = runBlocking {
        db.flowDao().upsert(entity("f1", "Bedtime quiet"))
        db.storeInstallDao().upsert(installRecord("f1", "bedtime-quiet", seq = 1))

        db.flowDao().deleteById("f1")

        assertNull(db.storeInstallDao().find("f1"))
    }

    @Test
    fun `copies of one store flow are counted per slug`() = runBlocking {
        listOf("a", "b", "c").forEach { db.flowDao().upsert(entity(it, it)) }
        db.storeInstallDao().upsert(installRecord("a", "bedtime-quiet", seq = 1))
        db.storeInstallDao().upsert(installRecord("b", "bedtime-quiet", seq = 2))
        db.storeInstallDao().upsert(installRecord("c", "low-battery-saver", seq = 1))

        assertEquals(2, db.storeInstallDao().maxInstallSeq("bedtime-quiet"))
        assertEquals(0, db.storeInstallDao().maxInstallSeq("never-installed"))
        assertEquals(listOf("a", "b"), db.storeInstallDao().findBySlug("bedtime-quiet").map { it.flowId })
    }

    @Test
    fun `a revocation is marked handled on every copy of the slug`() = runBlocking {
        listOf("a", "b", "c").forEach { db.flowDao().upsert(entity(it, it)) }
        db.storeInstallDao().upsert(installRecord("a", "bad-flow", seq = 1))
        db.storeInstallDao().upsert(installRecord("b", "bad-flow", seq = 2))
        db.storeInstallDao().upsert(installRecord("c", "good-flow", seq = 1))

        db.storeInstallDao().markRevoked("bad-flow", "malicious")

        assertEquals(listOf(true, true), db.storeInstallDao().findBySlug("bad-flow").map { it.revokedHandled })
        assertEquals(listOf("malicious", "malicious"), db.storeInstallDao().findBySlug("bad-flow").map { it.revokedReason })
        assertEquals(false, db.storeInstallDao().find("c")!!.revokedHandled)
        assertEquals(null, db.storeInstallDao().find("c")!!.revokedReason)
    }

    private fun entity(id: String, name: String) = FlowEntity(
        id = id, schemaVersion = 2, name = name, description = "", author = null, icon = null,
        iconColor = null, tags = "[]", enabled = false, createdAt = 1, updatedAt = 1, triggers = "[]",
        triggerLogic = "ANY", conditions = "[]", actions = "[]", variables = "[]",
        metadataJson = Json.encodeToString(testMetadata),
    )

    private fun installRecord(flowId: String, slug: String, seq: Int) = StoreInstallEntity(
        flowId = flowId, slug = slug, installSeq = seq, version = 1, setupValues = "{}",
        contentFingerprint = "fp", installedAt = 1,
    )
}
