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
package com.nexflow.data.backup

import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.toFlowJson
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * A backup survives losing the flow, on a real device: the app's own database and the platform's
 * own PBKDF2 and AES-GCM, neither of which the JVM tests use.
 */
@HiltAndroidTest
class BackupRoundTripTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var flows: FlowRepository

    @Inject
    lateinit var backups: BackupService

    private val id = UUID.randomUUID().toString()

    @Before
    fun setUp() {
        hiltRule.inject()
    }

    @After
    fun tearDown() = runBlocking { flows.delete(id) }

    @Test
    fun aDeletedFlowComesBackFromAnEncryptedBackup() = runBlocking {
        val draft = Flow(
            id = id, schemaVersion = 2, name = "Backup round trip", description = "", author = "",
            tags = emptyList(), enabled = false, createdAt = 1_000, updatedAt = 2_000,
            triggers = listOf(Trigger(id = "t1", type = TriggerType.MANUAL, config = emptyMap())),
            triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = emptyList(), variables = emptyList(),
        )
        val requirements = FlowCatalog.bundled.requirementsFor(draft.toFlowJson())
        flows.save(draft.copy(metadata = FlowMetadata(requirements, FlowExecution())))

        val backup = backups.create("correct horse".toCharArray())
        flows.delete(id)
        assertNull(flows.getById(id))
        val inspection = backups.inspect(backup.bytes, "correct horse".toCharArray())
        backups.restore(inspection, ConflictChoice.KEEP_BOTH) { it }

        val restored = requireNotNull(flows.getById(id))
        assertEquals(draft.name, restored.name)
        assertEquals(draft.createdAt, restored.createdAt)
        assertEquals(draft.triggers.single().type, restored.triggers.single().type)
    }
}
