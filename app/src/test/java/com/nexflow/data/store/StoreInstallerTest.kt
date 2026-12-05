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
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Installing through the real Room store: setup values land as literals, globals get a prefix per
 * copy and every use follows, and the flow arrives switched off with a record of where it came from.
 */
@RunWith(AndroidJUnit4::class)
class StoreInstallerTest {
    private lateinit var db: NexFlowDatabase
    private lateinit var installer: StoreInstaller
    private lateinit var globals: GlobalVariableRepositoryImpl
    private lateinit var flows: FlowRepositoryImpl

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), FlowSerializer.CURRENT_SCHEMA_VERSION, false)
        globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
        installer = StoreInstaller(flows, globals, db.storeInstallDao())
    }

    @After
    fun tearDown() = db.close()

    private val meta = StoreJson.json.decodeFromString(
        StoreMeta.serializer(),
        """
        {"slug":"home-counter","version":2,"languages":{"en":{"title":"Home counter"}},
         "setup":[{"id":"home_wifi","target":{"kind":"trigger","item":"t1","key":"ssid"},"label":{"en":"Home Wi-Fi"}}]}
        """,
    )

    private val flow = FlowSerializer.decode(
        """
        {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"Home counter","description":"",
         "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
         "triggers":[{"id":"t1","type":"WIFI","config":{"event":"CONNECTED","ssid":""}}],
         "trigger_logic":"ANY","conditions":[],
         "actions":[
           {"id":"a1","type":"SET_VARIABLE","config":{"variable_name":"g:count","value":"{{g:count}} + 1"},"order":0,"enabled":true},
           {"id":"a2","type":"NOTIFICATION","config":{"title":"Home","message":"Visit {{ g:count }}, not {{g:other}}"},"order":1,"enabled":true}
         ],
         "variables":[],"global_variables":[{"name":"count","type":"INTEGER","default_value":"0"}]}
        """,
    ).getOrThrow()

    @Test
    fun `an install fills setup in as text, renames its globals, and arrives switched off`() = runBlocking {
        val result = installer.install(meta, flow, mapOf("home_wifi" to "  MyHome  "))

        assertTrue("refused: $result", result is StoreInstaller.Result.Installed)
        val id = (result as StoreInstaller.Result.Installed).flowId
        assertNotEquals("a store flow never keeps the author's id", flow.id, id)
        val saved = flows.getById(id)!!
        assertFalse(saved.enabled)
        assertEquals("MyHome", saved.triggers.single().config["ssid"])
        val actions = saved.actions.associate { it.id to it.config }
        assertEquals("g:store_home_counter__count", actions.getValue("a1")["variable_name"])
        assertEquals("{{g:store_home_counter__count}} + 1", actions.getValue("a1")["value"])
        assertEquals(
            "an undeclared global is left alone; only the flow's own are renamed",
            "Visit {{g:store_home_counter__count}}, not {{g:other}}",
            actions.getValue("a2")["message"],
        )
        assertEquals(mapOf("store_home_counter__count" to "0"), globals.currentValues())

        val record = db.storeInstallDao().find(id)!!
        assertEquals("home-counter", record.slug)
        assertEquals(1, record.installSeq)
        assertEquals(2, record.version)
        assertTrue("MyHome" in record.setupValues)
    }

    @Test
    fun `an optional field left blank keeps the author's value and does not block the install`() = runBlocking {
        val optionalMeta = StoreJson.json.decodeFromString(
            StoreMeta.serializer(),
            """
            {"slug":"home-counter","version":2,"languages":{"en":{"title":"Home counter"}},
             "setup":[{"id":"home_wifi","optional":true,"target":{"kind":"trigger","item":"t1","key":"ssid"},"label":{"en":"Home Wi-Fi"}}]}
            """,
        )

        val blank = installer.install(optionalMeta, flow, emptyMap())
        val filled = installer.install(optionalMeta, flow, mapOf("home_wifi" to "MyHome"))

        assertEquals("", flows.getById((blank as StoreInstaller.Result.Installed).flowId)!!.triggers.single().config["ssid"])
        assertEquals("MyHome", flows.getById((filled as StoreInstaller.Result.Installed).flowId)!!.triggers.single().config["ssid"])
        // A required field is still required: the same meta without the flag refuses a blank.
        assertTrue(installer.install(meta, flow, emptyMap()) is StoreInstaller.Result.Refused)
    }

    @Test
    fun `the new flow is named in the store's text for the user's language`() = runBlocking {
        val localized = StoreMeta.Text("到家開啟鈴聲", "連上家裡的 Wi-Fi 時開鈴聲")

        val named = installer.install(meta, flow, mapOf("home_wifi" to "A"), localized) as StoreInstaller.Result.Installed
        val untouched = installer.install(meta, flow, mapOf("home_wifi" to "B")) as StoreInstaller.Result.Installed

        assertEquals("到家開啟鈴聲", flows.getById(named.flowId)!!.name)
        assertEquals("連上家裡的 Wi-Fi 時開鈴聲", flows.getById(named.flowId)!!.description)
        assertEquals("Home counter", flows.getById(untouched.flowId)!!.name) // no text: the author's own
    }

    @Test
    fun `a second copy gets its own numbered globals`() = runBlocking {
        installer.install(meta, flow, mapOf("home_wifi" to "A"))
        val second = installer.install(meta, flow, mapOf("home_wifi" to "B")) as StoreInstaller.Result.Installed

        assertEquals(2, db.storeInstallDao().find(second.flowId)!!.installSeq)
        assertEquals(setOf("store_home_counter__count", "store_home_counter_2__count"), globals.currentValues().keys)
    }

    @Test
    fun `globals left behind by a deleted copy are not shared with the next one`() = runBlocking {
        val first = installer.install(meta, flow, mapOf("home_wifi" to "A")) as StoreInstaller.Result.Installed
        flows.delete(first.flowId) // the user kept its variables

        val next = installer.install(meta, flow, mapOf("home_wifi" to "B")) as StoreInstaller.Result.Installed

        assertEquals(2, db.storeInstallDao().find(next.flowId)!!.installSeq)
    }

    @Test
    fun `a missing setup value or a variable in one is refused before anything is saved`() = runBlocking {
        val missing = installer.install(meta, flow, emptyMap())
        val variable = installer.install(meta, flow, mapOf("home_wifi" to "{{trigger.text}}"))

        assertEquals(StoreInstaller.Result.Refused(StoreInstallError.MissingSetup(listOf("home_wifi"))), missing)
        assertEquals(StoreInstaller.Result.Refused(StoreInstallError.VariableInSetup(listOf("home_wifi"))), variable)
        assertTrue(db.storeInstallDao().findBySlug("home-counter").isEmpty())
        assertTrue(globals.currentValues().isEmpty())
    }

    @Test
    fun `the fingerprint ignores setup answers and device state but not the flow itself`() {
        val a = (StoreInstaller.prepare(meta, flow, mapOf("home_wifi" to "A"), 1, "x") as StoreInstaller.Prepared.Ready).flow
        val b = (StoreInstaller.prepare(meta, flow, mapOf("home_wifi" to "B"), 1, "y") as StoreInstaller.Prepared.Ready).flow

        assertEquals(StoreInstaller.fingerprint(a, meta.setup), StoreInstaller.fingerprint(b.copy(enabled = true), meta.setup))
        assertNotEquals(
            StoreInstaller.fingerprint(a, meta.setup),
            StoreInstaller.fingerprint(a.copy(name = "Edited"), meta.setup),
        )
    }

    @Test
    fun `prefixes that would collide across slugs are skipped`() {
        // "home-counter" copy 2 and "home-counter-2" copy 1 both map to store_home_counter_2.
        val taken = setOf("store_home_counter_2__count")
        assertEquals(2, StoreInstaller.nextInstallSeq("home-counter-2", 0, taken))
        assertEquals(1, StoreInstaller.nextInstallSeq("home-counter-2", 0, emptySet()))
    }
}
