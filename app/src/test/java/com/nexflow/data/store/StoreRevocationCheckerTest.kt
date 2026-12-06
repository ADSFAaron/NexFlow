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
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.StoreRevoked
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

/**
 * What the revocation check does to installed flows, and — as much — when it does not touch the
 * network at all.
 */
@RunWith(AndroidJUnit4::class)
class StoreRevocationCheckerTest {
    private lateinit var db: NexFlowDatabase
    private lateinit var flows: FlowRepositoryImpl
    private lateinit var installer: StoreInstaller

    private var now = 10 * HOUR
    private var reads = 0
    private var answer: () -> StoreIndexLoad = { load() }
    private val told = mutableListOf<Pair<String, Boolean>>()
    private var checked = 0L

    private val lastCheck = object : StoreRevocationChecker.LastCheck {
        override fun get() = checked
        override fun set(millis: Long) {
            checked = millis
        }
    }

    private lateinit var checker: StoreRevocationChecker

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), FlowSerializer.CURRENT_SCHEMA_VERSION, false)
        installer = StoreInstaller(flows, GlobalVariableRepositoryImpl(db.globalVariableDao()), db.storeInstallDao())
        checker = StoreRevocationChecker(
            loadIndex = {
                reads++
                answer()
            },
            installs = db.storeInstallDao(),
            flows = flows,
            tell = { name, malicious -> told += name to malicious },
            lastCheck = lastCheck,
            clock = { now },
        )
    }

    @After
    fun tearDown() = db.close()

    private fun load(vararg revoked: StoreRevoked.Entry, problem: StoreProblem? = null) = StoreIndexLoad(
        StoreIndex(generatedAt = "2026-12-06T00:00:00Z", flows = emptyList(), revoked = revoked.toList()),
        problem,
    )

    private fun revoked(reason: String, slug: String = "home-notes") = StoreRevoked.Entry(slug, reason, "2026-12-06")

    private suspend fun install(): String {
        val meta = StoreJson.json.decodeFromString(
            StoreMeta.serializer(),
            """{"slug":"home-notes","version":1,"languages":{"en":{"title":"Home notes"}},"setup":[]}""",
        )
        val flow = FlowSerializer.decode(
            """
            {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"Home notes","description":"",
             "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
             "triggers":[{"id":"t1","type":"WIFI","config":{"event":"CONNECTED","ssid":"Home"}}],
             "trigger_logic":"ANY","conditions":[],
             "actions":[{"id":"a1","type":"NOTIFICATION","config":{"title":"Home","message":"hi"},"order":0,"enabled":true}],
             "variables":[]}
            """,
        ).getOrThrow()
        val id = (installer.install(meta, flow, emptyMap()) as StoreInstaller.Result.Installed).flowId
        flows.setEnabled(id, true)
        return id
    }

    @Test
    fun `a flow withdrawn as malicious is switched off, announced once, and remembered`() = runBlocking {
        val id = install()
        answer = { load(revoked("malicious")) }

        checker.checkIfDue()

        assertFalse(flows.getById(id)!!.enabled)
        assertEquals(listOf("Home notes" to true), told)
        assertEquals("malicious", db.storeInstallDao().find(id)!!.revokedReason)
        assertTrue(db.storeInstallDao().find(id)!!.revokedHandled)

        // Switched back on by the user on purpose: the next check must not undo that or nag again.
        flows.setEnabled(id, true)
        now += 7 * HOUR
        checker.checkIfDue()

        assertTrue(flows.getById(id)!!.enabled)
        assertEquals(1, told.size)
    }

    @Test
    fun `a flow reported broken only notifies and stays on`() = runBlocking {
        val id = install()
        answer = { load(revoked("broken")) }

        checker.checkIfDue()

        assertTrue("broken is information, not a verdict", flows.getById(id)!!.enabled)
        assertEquals(listOf("Home notes" to false), told)
        assertEquals("broken", db.storeInstallDao().find(id)!!.revokedReason)
    }

    @Test
    fun `a broken flow later found malicious is switched off, the other way round changes nothing`() = runBlocking {
        val id = install()
        answer = { load(revoked("broken")) }
        checker.checkIfDue()

        answer = { load(revoked("malicious")) }
        now += 7 * HOUR
        checker.checkIfDue()

        assertFalse(flows.getById(id)!!.enabled)
        assertEquals(listOf("Home notes" to false, "Home notes" to true), told)

        answer = { load(revoked("broken")) }
        now += 7 * HOUR
        checker.checkIfDue()

        assertEquals("malicious stays malicious", "malicious", db.storeInstallDao().find(id)!!.revokedReason)
        assertEquals(2, told.size)
    }

    @Test
    fun `another flow being revoked does not touch this one`() = runBlocking {
        val id = install()
        answer = { load(revoked("malicious", slug = "something-else")) }

        checker.checkIfDue()

        assertTrue(flows.getById(id)!!.enabled)
        assertTrue(told.isEmpty())
        assertNull(db.storeInstallDao().find(id)!!.revokedReason)
    }

    @Test
    fun `nothing is asked of the network when nothing from the store is installed`() = runBlocking {
        checker.checkIfDue()

        assertEquals(0, reads)
    }

    @Test
    fun `the store is asked at most every six hours`() = runBlocking {
        install()
        checker.checkIfDue()
        assertEquals(1, reads)

        now += 5 * HOUR
        checker.checkIfDue()
        assertEquals("still inside the window", 1, reads)

        now += 2 * HOUR
        checker.checkIfDue()
        assertEquals(2, reads)
    }

    @Test
    fun `a failed read is silent, is not counted as a check, and is not retried at once`() = runBlocking {
        val id = install()
        answer = { StoreIndexLoad(null, StoreProblem.OFFLINE) }

        checker.checkIfDue()

        assertEquals(0L, checked)
        assertTrue(flows.getById(id)!!.enabled)
        assertTrue(told.isEmpty())

        now += 60_000
        checker.checkIfDue()
        assertEquals("returning to the app a minute later must not hit the network again", 1, reads)

        answer = { load(revoked("malicious")) }
        now += StoreRevocationChecker.RETRY_MS
        checker.checkIfDue()
        assertEquals(2, reads)
        assertFalse(flows.getById(id)!!.enabled)
    }

    @Test
    fun `an exception from the network does not escape`() = runBlocking {
        install()
        answer = { throw IOException("no route") }

        checker.checkIfDue()

        assertEquals(0L, checked)
        assertTrue(told.isEmpty())
    }

    @Test
    fun `a revocation in the cached index is still acted on when the refresh failed`() = runBlocking {
        val id = install()
        answer = { load(revoked("malicious"), problem = StoreProblem.OFFLINE) }

        checker.checkIfDue()

        assertFalse(flows.getById(id)!!.enabled)
        assertEquals("but it does not count as a successful check", 0L, checked)
    }

    @Test
    fun `starting the app process does not reach for the store`() {
        // The check belongs to MainActivity (in front). Application.onCreate runs for every
        // process start — a boot, a widget, a broadcast — and must never be where it is called.
        val source = File("src/main/java/com/nexflow/NexFlowApplication.kt").readText()
        for (name in listOf("StoreRevocationChecker", "FlowStoreClient", "checkIfDue")) {
            assertFalse("NexFlowApplication must not use $name", source.contains(name))
        }
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
    }
}
