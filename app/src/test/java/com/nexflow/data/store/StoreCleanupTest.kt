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
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** What deleting a store flow offers to take with it, against the real Room tables. */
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
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), FlowSerializer.CURRENT_SCHEMA_VERSION, false)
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

    private val flow = FlowSerializer.decode(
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
        id = "other", schemaVersion = 1, name = "mine", description = "", author = null, tags = emptyList(),
        enabled = false, createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = text.mapIndexed { i, t -> Action("x$i", ActionType.NOTIFICATION, mapOf("message" to t), i, true) },
        variables = emptyList(),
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
}
