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
package com.nexflow.ui.store

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.store.StoreInstaller
import com.nexflow.data.store.StoreSecrets
import com.nexflow.data.toDomain
import com.nexflow.testing.decodeV1
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The whole trip: an author makes a submission with the wizard, and a different phone, with an
 * empty database, installs exactly the text the author copied. What the author left behind must not
 * be in it, and what the installer types must land where the author's value was.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class StoreSubmitRoundTripTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private lateinit var authorDb: NexFlowDatabase
    private lateinit var installerDb: NexFlowDatabase

    private val authorsValues = listOf(
        "Aaron-Home-5G", "sk-live-123456", "+886912345678",
        "com.example.music", "com.example.podcasts", "My shortcut", "com.example.pay",
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        authorDb = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        installerDb = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        authorDb.close()
        installerDb.close()
        Dispatchers.resetMain()
    }

    /** Every kind of personal value at once: a trigger's, a token, a number, two apps, and a shortcut with its extra keys. */
    private val authorsFlow = """
        {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"Home arrival","description":"Tell me I am home",
         "tags":["home"],"enabled":true,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
         "triggers":[{"id":"11111111-1111-4111-8111-aaaaaaaaaaa1","type":"WIFI","config":{"event":"CONNECTED","ssid":"Aaron-Home-5G"}}],
         "trigger_logic":"ANY","conditions":[],
         "actions":[
           {"id":"11111111-1111-4111-8111-bbbbbbbbbbb1","type":"HTTP_REQUEST","config":{"url":"https://api.example.com/arrived","method":"POST","headers":"Authorization: Bearer sk-live-123456"},"order":0,"enabled":true},
           {"id":"11111111-1111-4111-8111-bbbbbbbbbbb2","type":"SEND_SMS","config":{"number":"+886912345678","message":"home"},"order":1,"enabled":true},
           {"id":"11111111-1111-4111-8111-bbbbbbbbbbb3","type":"OPEN_APP","config":{"package_name":"com.example.music"},"order":2,"enabled":true},
           {"id":"11111111-1111-4111-8111-bbbbbbbbbbb4","type":"OPEN_APP","config":{"package_name":"com.example.podcasts"},"order":3,"enabled":true},
           {"id":"11111111-1111-4111-8111-bbbbbbbbbbb5","type":"LAUNCH_SHORTCUT","config":{"intent_uri":"intent:#Intent;component=com.example.pay/.Main;end","label":"My shortcut","package_name":"com.example.pay"},"order":4,"enabled":true}],
         "variables":[]}
    """

    private fun authorsViewModel(): StoreSubmitViewModel {
        val flows = FlowRepositoryImpl(authorDb, authorDb.flowDao(), authorDb.executionLogDao(), authorDb.executionStepDao())
        val flow = decodeV1(authorsFlow).getOrThrow().toDomain(forceDisabled = false)
        runBlocking { flows.save(flow) }
        val vm = StoreSubmitViewModel(
            SavedStateHandle(mapOf(StoreSubmitViewModel.ARG_FLOW_ID to flow.id)),
            flows,
            GlobalVariableRepositoryImpl(authorDb.globalVariableDao()),
            StoreSecrets(authorDb.storeInstallDao()),
            context,
        )
        runBlocking { vm.state.first { it.loaded } }
        return vm
    }

    private fun StoreSubmitViewModel.submit(): String {
        askForAll()
        next()
        next()
        return packageText() ?: error("the wizard produced nothing: ${state.value.built?.problems}")
    }

    /** What the store's bot hands the installing phone: the flow and meta of the text, as stored. */
    private fun asTheStoreSendsIt(text: String): Pair<StoreMeta, FlowJson> {
        val root = StoreJson.json.parseToJsonElement(text).jsonObject
        val meta = StoreJson.json.decodeFromJsonElement(StoreMeta.serializer(), root.getValue("meta"))
        val flow = FlowSerializer.decode(root.getValue("flow").toString()).getOrThrow()
        return meta to flow
    }

    @Test
    fun `none of the author's values are in what is submitted`() {
        val text = authorsViewModel().submit()

        authorsValues.forEach { assertFalse("\"$it\" is in the submission", it in text) }
    }

    @Test
    fun `every value the author handed to the installer becomes a question, and the answers land where the values were`() {
        val text = authorsViewModel().submit()
        val (meta, flow) = asTheStoreSendsIt(text)
        // ssid, headers, number, two apps, and the shortcut's address, name and app.
        assertEquals("eight personal values, eight questions", 8, meta.setup.size)

        // A different phone: its own empty database, and an answer for every question.
        val flows = FlowRepositoryImpl(installerDb, installerDb.flowDao(), installerDb.executionLogDao(), installerDb.executionStepDao())
        val installer = StoreInstaller(flows, GlobalVariableRepositoryImpl(installerDb.globalVariableDao()), installerDb.storeInstallDao())
        val answers = meta.setup.associate { it.id to "answer-for-${it.target.key}-${it.target.item.takeLast(2)}" }

        val result = runBlocking { installer.install(meta, flow, answers) }

        assertTrue("the installing phone refused it: $result", result is StoreInstaller.Result.Installed)
        val saved = runBlocking { flows.getById((result as StoreInstaller.Result.Installed).flowId) }!!
        assertFalse("a store flow arrives switched off", saved.enabled)
        meta.setup.forEach { field ->
            val config = when (field.target.kind) {
                "trigger" -> saved.triggers.first { it.id == field.target.item }.config
                "action" -> saved.actions.first { it.id == field.target.item }.config
                else -> error("unexpected kind ${field.target.kind}")
            }
            assertEquals(
                "${field.target.kind} ${field.target.item.takeLast(2)} ${field.target.key}",
                answers.getValue(field.id),
                config[field.target.key],
            )
        }
        val installed = saved.triggers.map { it.config } + saved.actions.map { it.config }
        authorsValues.forEach { value ->
            assertTrue("\"$value\" reached the other phone", installed.none { cfg -> cfg.values.any { value in it } })
        }
    }

    @Test
    fun `two steps of one type stay two questions that cannot be mixed up`() {
        val (meta, _) = asTheStoreSendsIt(authorsViewModel().submit())

        val apps = meta.setup.filter { it.target.key == "package_name" && it.target.kind == "action" }
        assertTrue("both Open app steps and the shortcut's app", apps.size >= 3)
        assertEquals("each question points at its own step", apps.size, apps.map { it.target.item to it.target.key }.toSet().size)
        assertEquals("and has its own id", meta.setup.size, meta.setup.map { it.id }.toSet().size)
    }

    @Test
    fun `the token is asked for as a secret, so it is hidden on the other phone`() {
        val (meta, _) = asTheStoreSendsIt(authorsViewModel().submit())

        assertTrue(meta.setup.single { it.target.key == "headers" }.secret)
        assertFalse(meta.setup.single { it.target.key == "number" }.secret)
    }
}
