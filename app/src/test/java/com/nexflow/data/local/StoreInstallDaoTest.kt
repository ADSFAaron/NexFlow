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

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.data.local.entity.FlowEntity
import com.nexflow.data.local.entity.StoreInstallEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The install record has to live exactly as long as its flow, through edits and deletion. */
@RunWith(AndroidJUnit4::class)
class StoreInstallDaoTest {
    private lateinit var db: NexFlowDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `editing an installed flow keeps where it came from`() = runBlocking {
        db.flowDao().upsert(flow("f1", "Bedtime quiet"))
        db.storeInstallDao().upsert(install("f1", "bedtime-quiet", seq = 1))

        // Every save of the flow goes through upsert; a delete-then-insert would cascade the record away.
        db.flowDao().upsert(flow("f1", "Bedtime quiet, edited"))

        assertNotNull(db.storeInstallDao().find("f1"))
    }

    @Test
    fun `deleting the flow deletes its install record`() = runBlocking {
        db.flowDao().upsert(flow("f1", "Bedtime quiet"))
        db.storeInstallDao().upsert(install("f1", "bedtime-quiet", seq = 1))

        db.flowDao().deleteById("f1")

        assertNull(db.storeInstallDao().find("f1"))
    }

    @Test
    fun `copies of one store flow are counted per slug`() = runBlocking {
        listOf("a", "b", "c").forEach { db.flowDao().upsert(flow(it, it)) }
        db.storeInstallDao().upsert(install("a", "bedtime-quiet", seq = 1))
        db.storeInstallDao().upsert(install("b", "bedtime-quiet", seq = 2))
        db.storeInstallDao().upsert(install("c", "low-battery-saver", seq = 1))

        assertEquals(2, db.storeInstallDao().maxInstallSeq("bedtime-quiet"))
        assertEquals(0, db.storeInstallDao().maxInstallSeq("never-installed"))
        assertEquals(listOf("a", "b"), db.storeInstallDao().findBySlug("bedtime-quiet").map { it.flowId })
    }

    @Test
    fun `a revocation is marked handled on every copy of the slug`() = runBlocking {
        listOf("a", "b", "c").forEach { db.flowDao().upsert(flow(it, it)) }
        db.storeInstallDao().upsert(install("a", "bad-flow", seq = 1))
        db.storeInstallDao().upsert(install("b", "bad-flow", seq = 2))
        db.storeInstallDao().upsert(install("c", "good-flow", seq = 1))

        db.storeInstallDao().markRevoked("bad-flow", "malicious")

        assertEquals(listOf(true, true), db.storeInstallDao().findBySlug("bad-flow").map { it.revokedHandled })
        assertEquals(listOf("malicious", "malicious"), db.storeInstallDao().findBySlug("bad-flow").map { it.revokedReason })
        assertEquals(false, db.storeInstallDao().find("c")!!.revokedHandled)
        assertEquals(null, db.storeInstallDao().find("c")!!.revokedReason)
    }

    private fun flow(id: String, name: String) = FlowEntity(
        id = id, schemaVersion = 1, name = name, description = "", author = null, icon = null,
        iconColor = null, tags = "[]", enabled = false, createdAt = 1, updatedAt = 1, triggers = "[]",
        triggerLogic = "ANY", conditions = "[]", actions = "[]", variables = "[]", metadataJson = null,
    )

    private fun install(flowId: String, slug: String, seq: Int) = StoreInstallEntity(
        flowId = flowId, slug = slug, installSeq = seq, version = 1, setupValues = "{}",
        contentFingerprint = "fp", installedAt = 1,
    )
}
