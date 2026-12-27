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
import com.nexflow.core.automation.model.ExecutionLog
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.testing.decodeV1
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Updating and restoring through the real Room store. What matters most: the flow's row (and so
 * its execution history) survives, a flow the user edited is never overwritten, and a version that
 * asks for more trust arrives switched off.
 */
@RunWith(AndroidJUnit4::class)
class StoreUpdaterTest {
    private lateinit var db: NexFlowDatabase
    private lateinit var installer: StoreInstaller
    private lateinit var updater: StoreUpdater
    private lateinit var flows: FlowRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
        val globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
        installer = StoreInstaller(flows, globals, db.storeInstallDao())
        updater = StoreUpdater(flows, globals, db.storeInstallDao())
    }

    @After
    fun tearDown() = db.close()

    private fun meta(version: Int, extraSetup: String = "") = StoreJson.json.decodeFromString(
        StoreMeta.serializer(),
        """
        {"slug":"home-notes","version":$version,"languages":{"en":{"title":"Home notes"}},
         "setup":[{"id":"home_wifi","target":{"kind":"trigger","item":"t1","key":"ssid"},"label":{"en":"Home Wi-Fi"}}$extraSetup]}
        """,
    )

    private fun flow(message: String, extraAction: String = "") = decodeV1(
        """
        {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"Home notes","description":"",
         "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
         "triggers":[{"id":"t1","type":"WIFI","config":{"event":"CONNECTED","ssid":""}}],
         "trigger_logic":"ANY","conditions":[],
         "actions":[
           {"id":"a1","type":"NOTIFICATION","config":{"title":"Home","message":"$message"},"order":0,"enabled":true}$extraAction
         ],
         "variables":[]}
        """,
    ).getOrThrow()

    private val sms = """,{"id":"a2","type":"HTTP_REQUEST","config":{"url":"https://example.com/hook","method":"GET"},"order":1,"enabled":true}"""
    private val extraField = """,{"id":"home_pin","target":{"kind":"action","item":"a1","key":"title"},"label":{"en":"Title"}}"""

    private suspend fun installV1(wifi: String = "MyHome"): String =
        (installer.install(meta(1), flow("one"), mapOf("home_wifi" to wifi)) as StoreInstaller.Result.Installed).flowId

    @Test
    fun `an untouched install is not modified, whether or not it is switched on`() = runBlocking {
        val id = installV1()
        assertEquals(false, updater.isModified(id))

        flows.setEnabled(id, true)

        assertEquals("on/off is device state, not an edit", false, updater.isModified(id))
    }

    @Test
    fun `an update rewrites the same flow, keeps its history, setup answers and on-off state`() = runBlocking {
        val id = installV1()
        flows.setEnabled(id, true)
        flows.saveExecutionLog(ExecutionLog("log-1", id, 1L, ExecutionStatus.SUCCESS, null, 5L))

        val result = updater.update(id, meta(2), flow("one"), text = StoreMeta.Text("Renamed", "New words."))

        assertEquals(StoreUpdater.UpdateResult.Updated(id, disabledForChange = false), result)
        val saved = flows.getById(id)!!
        assertEquals("Renamed", saved.name)
        assertEquals("the setup answer is applied again", "MyHome", saved.triggers.single().config["ssid"])
        assertTrue("an update that changes nothing the flow does leaves it on", saved.enabled)
        assertEquals("the execution history must survive an update", listOf("log-1"), flows.observeLogsForFlow(id).first().map { it.id })
        assertEquals(1, db.storeInstallDao().findBySlug("home-notes").size)
        val record = db.storeInstallDao().find(id)!!
        assertEquals(2, record.version)
        assertEquals("the update can be undone", StoreUpdater.Restorable.UNDO, StoreUpdater.restorable(record))
        assertEquals("a second update must see the first one as unmodified", false, updater.isModified(id))
    }

    @Test
    fun `a copy installed before targets were recorded updates when untouched and is protected when edited`() = runBlocking {
        // 1.9.0 did not record the setup targets. Its row reads as null, which must not make every
        // filled-in copy look edited, or no copy installed by 1.9.0 could ever be updated.
        val untouched = installV1()
        db.storeInstallDao().upsert(db.storeInstallDao().find(untouched)!!.copy(setupTargets = null))
        val edited = installV1(wifi = "Other")
        db.storeInstallDao().upsert(db.storeInstallDao().find(edited)!!.copy(setupTargets = null))
        flows.updateExisting(edited) { f ->
            f.copy(actions = f.actions.map { it.copy(configJson = JsonObject(it.configJson + ("message" to JsonPrimitive("mine")))) })
        }

        assertTrue(updater.update(untouched, meta(2), flow("two")) is StoreUpdater.UpdateResult.Updated)
        assertEquals("MyHome", flows.getById(untouched)!!.triggers.single().config["ssid"])
        assertEquals("the update records the targets it learned", false, db.storeInstallDao().find(untouched)!!.setupTargets == null)

        assertEquals(StoreUpdater.UpdateResult.Modified, updater.update(edited, meta(2), flow("two")))
        assertEquals("mine", flows.getById(edited)!!.actions.single().config["message"])
    }

    @Test
    fun `a flow the user edited is left exactly as it is`() = runBlocking {
        val id = installV1()
        flows.updateExisting(id) { f ->
            f.copy(actions = f.actions.map { it.copy(configJson = JsonObject(it.configJson + ("message" to JsonPrimitive("mine")))) })
        }

        val result = updater.update(id, meta(2), flow("two"))

        assertEquals(StoreUpdater.UpdateResult.Modified, result)
        assertEquals("mine", flows.getById(id)!!.actions.single().config["message"])
        assertEquals(1, db.storeInstallDao().find(id)!!.version)
        assertNull(db.storeInstallDao().find(id)!!.previousFlowJson)
    }

    @Test
    fun `a version that adds a risky action arrives switched off`() = runBlocking {
        val id = installV1()
        flows.setEnabled(id, true)

        val result = updater.update(id, meta(2), flow("two", sms))

        assertEquals(StoreUpdater.UpdateResult.Updated(id, disabledForChange = true), result)
        assertFalse(flows.getById(id)!!.enabled)
        assertEquals(2, flows.getById(id)!!.actions.size)
    }

    @Test
    fun `a flow that was already off stays off and is not reported as disabled by the update`() = runBlocking {
        val id = installV1()

        val result = updater.update(id, meta(2), flow("two", sms))

        assertEquals(StoreUpdater.UpdateResult.Updated(id, disabledForChange = false), result)
        assertFalse(flows.getById(id)!!.enabled)
    }

    @Test
    fun `a new required setup field has to be answered, and the answer is kept`() = runBlocking {
        val id = installV1()
        val v2 = meta(2, extraField)
        assertEquals(listOf("home_pin"), StoreUpdater.newFields(db.storeInstallDao().find(id)!!, v2).map { it.id })

        val refused = updater.update(id, v2, flow("two"))

        assertEquals(StoreUpdater.UpdateResult.Refused(StoreInstallError.MissingSetup(listOf("home_pin"))), refused)
        assertEquals("a refused update changes nothing", 1, db.storeInstallDao().find(id)!!.version)
        assertEquals("one", flows.getById(id)!!.actions.single().config["message"])

        val done = updater.update(id, v2, flow("two"), mapOf("home_pin" to "Hello"))

        assertTrue(done is StoreUpdater.UpdateResult.Updated)
        assertEquals("Hello", flows.getById(id)!!.actions.single().config["title"])
        assertEquals("MyHome", flows.getById(id)!!.triggers.single().config["ssid"])
    }

    @Test
    fun `restore puts the old version, its setup and its version number back, and can be undone`() = runBlocking {
        val id = installV1()
        updater.update(id, meta(2, extraField), flow("two"), mapOf("home_pin" to "Hello"))

        val back = updater.restore(id)

        assertEquals(StoreUpdater.RestoreResult.Restored(id, 1), back)
        val restored = flows.getById(id)!!
        assertEquals("one", restored.actions.single().config["message"])
        assertEquals("Home", restored.actions.single().config["title"])
        assertEquals("MyHome", restored.triggers.single().config["ssid"])
        val record = db.storeInstallDao().find(id)!!
        assertEquals(1, record.version)
        assertEquals("a restored flow counts as unmodified, so it can be updated again", false, updater.isModified(id))
        assertEquals("restoring again goes forward", StoreUpdater.Restorable.REDO, StoreUpdater.restorable(record))

        assertEquals(StoreUpdater.RestoreResult.Restored(id, 2), updater.restore(id))
        assertEquals("two", flows.getById(id)!!.actions.single().config["message"])
    }

    @Test
    fun `there is nothing to restore before the first update`() = runBlocking {
        val id = installV1()

        assertEquals(StoreUpdater.RestoreResult.NothingToRestore, updater.restore(id))
        assertEquals(StoreUpdater.RestoreResult.NotInstalled, updater.restore("nope"))
        assertEquals(StoreUpdater.UpdateResult.NotInstalled, updater.update("nope", meta(2), flow("two")))
    }

    @Test
    fun `any change to what the flow does switches it off`() = runBlocking {
        val id = installV1()
        flows.setEnabled(id, true)

        val result = updater.update(id, meta(2), flow("two"))

        assertEquals(StoreUpdater.UpdateResult.Updated(id, disabledForChange = true), result)
        assertFalse(flows.getById(id)!!.enabled)
        assertEquals("two", flows.getById(id)!!.actions.single().config["message"])
    }

    @Test
    fun `triggers, conditions, steps and variables all count, the store's wording does not`() {
        val base = flow("one", sms)
        fun changed(new: FlowJson) = StoreUpdater.behaviourChanged(old = base, new = new)

        assertFalse(changed(base.copy(name = "x", description = "y", tags = listOf("z"), updatedAt = "2027-01-01T00:00:00Z")))
        assertTrue("same call, other address", changed(flow("one", sms.replace("example.com", "other.example.org"))))
        assertTrue("a step removed", changed(flow("one")))
        assertTrue("a trigger setting removed", changed(base.copy(triggers = base.triggers.map { it.copy(config = JsonObject(it.config - "event")) })))
        assertTrue("a trigger added", changed(base.copy(triggers = base.triggers + base.triggers)))
        assertTrue(changed(base.copy(triggerLogic = "ALL")))
        assertTrue("a step switched off", changed(base.copy(actions = base.actions.map { it.copy(enabled = false) })))
        assertTrue(changed(base.copy(variables = listOf(VariableJson("body", "STRING", JsonPrimitive("hello"))))))
    }
}
