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

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nexflow.core.automation.model.ExecutionLog
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.BackupCodec
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.toDomain
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/**
 * A backup survives losing everything it holds, on a real device: the app's own database file and
 * folders, and the platform's own PBKDF2 and AES-GCM, none of which the JVM tests use. The rules
 * about what a backup contains are BackupServiceTest's job; here each kind of data makes the trip once.
 *
 * Every secret below is made up.
 */
@HiltAndroidTest
class BackupRoundTripTest {

    @get:Rule
    val hiltRule = HiltAndroidRule(this)

    @Inject
    lateinit var flows: FlowRepository

    @Inject
    lateinit var globals: GlobalVariableRepository

    @Inject
    lateinit var installs: StoreInstallDao

    @Inject
    lateinit var backups: BackupService

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val id = UUID.randomUUID().toString()
    private val global = "roundtrip_" + id.take(8)
    private val secretGlobal = global + "_token"
    private val wallpaper = File(context.filesDir, "wallpapers/wp_${UUID.randomUUID()}.img")
    private val pixels = ByteArray(4096) { (it * 31).toByte() }

    @Before
    fun setUp() = runBlocking {
        hiltRule.inject()
        wallpaper.parentFile!!.mkdirs()
        wallpaper.writeBytes(pixels)
        flows.save(flow())
        globals.save(GlobalVariable(global, VariableType.STRING, "at first", "by now"))
        globals.save(GlobalVariable(secretGlobal, VariableType.STRING, GLOBAL_SECRET, GLOBAL_SECRET))
        installs.upsert(install())
    }

    @After
    fun tearDown() = loseEverything()

    private fun loseEverything() = runBlocking {
        // The store record goes with its flow.
        flows.delete(id)
        globals.delete(global)
        globals.delete(secretGlobal)
        wallpaper.delete()
        Unit
    }

    @Test
    fun aPasswordBackupBringsEverythingBackSwitchedOff() = runBlocking {
        val before = requireNotNull(flows.getById(id))
        val backup = backups.create(PASSWORD.toCharArray())
        loseEverything()
        assertNull(flows.getById(id))
        assertNull(installs.find(id))
        assertNull(globals.currentValues()[global])
        assertFalse(wallpaper.exists())

        val inspection = backups.inspect(backup.bytes, PASSWORD.toCharArray())
        val outcome = backups.restore(inspection, ConflictChoice.KEEP_BOTH) { it }

        assertTrue(BackupCodec.isEncrypted(backup.bytes))
        val restored = requireNotNull(flows.getById(id))
        // Everything the flow was, HTTP token and variables included, except that it is off.
        assertTrue(before.enabled)
        assertEquals(before.copy(enabled = false), restored)
        assertEquals("Authorization: Bearer $TOKEN", restored.actions.first().config["headers"])
        assertEquals(PLATE, restored.variables.single().defaultValue)
        assertEquals(listOf(id), outcome.enableable.map { it.id }.filter { it == id })

        val variable = globals.observeAll().first().single { it.name == global }
        assertEquals("at first", variable.defaultValue)
        assertEquals("by now", variable.currentValue)
        assertEquals(GLOBAL_SECRET, globals.currentValues()[secretGlobal])
        assertArrayEquals(pixels, wallpaper.readBytes())
        assertEquals(install(), installs.find(id))
    }

    @Test
    fun aBackupWithoutAPasswordHasNoSecretInItsBytes() = runBlocking {
        val text = backups.create(null).bytes.decodeToString()

        // Readable, so a secret would show; the flow itself is there.
        assertTrue(FLOW_NAME in text)
        for (secret in listOf(TOKEN, PLATE, STORE_SECRET, GLOBAL_SECRET)) assertFalse("$secret is in the file", secret in text)
    }

    @Test
    fun replacingAFlowKeepsItsRunHistory() = runBlocking {
        val log = ExecutionLog(
            id = UUID.randomUUID().toString(),
            flowId = id,
            triggeredAt = 1_000,
            status = ExecutionStatus.SUCCESS,
            errorMessage = null,
            executionDurationMs = 5,
        )
        flows.saveExecutionLog(log)
        val backup = backups.create(PASSWORD.toCharArray())
        flows.save(requireNotNull(flows.getById(id)).copy(name = "Edited since"))

        val inspection = backups.inspect(backup.bytes, PASSWORD.toCharArray())
        assertEquals(BackupCandidate.Match.DIFFERENT, inspection.candidates.single { it.flow.id == id }.match)
        backups.restore(inspection, ConflictChoice.REPLACE) { it }

        assertEquals(FLOW_NAME, flows.getById(id)?.name)
        assertEquals(listOf(log.id), flows.observeLogsForFlow(id).first().map { it.id })
    }

    private fun flow(): Flow {
        val json = FlowSerializer.decode(
            """
            {"schema_version":2,"id":"$id","name":"$FLOW_NAME","description":"","tags":[],"enabled":true,
             "created_at":"2026-01-02T03:04:05Z","updated_at":"2026-02-03T04:05:06Z",
             "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
             "actions":[
               {"id":"a1","type":"HTTP_REQUEST","order":0,"enabled":true,"config":
                 {"url":"https://example.com/in","method":"POST","headers":"Authorization: Bearer $TOKEN"}},
               {"id":"a2","type":"SET_WALLPAPER","order":1,"enabled":true,"config":{"image":"${wallpaper.path}"}}],
             "variables":[{"name":"plate","type":"STRING","default_value":"$PLATE","ask_on_run":true}],
             "execution":{}}
            """.trimIndent(),
        ).getOrThrow()
        return json.copy(requirements = FlowCatalog.bundled.requirementsFor(json)).toDomain(forceDisabled = false)
    }

    private fun install() = StoreInstallEntity(
        flowId = id,
        slug = "round-trip",
        installSeq = 1,
        version = 2,
        setupValues = """{"token":"$STORE_SECRET"}""",
        secretIds = """["token"]""",
        contentFingerprint = "abc",
        setupTargets = "[]",
        installedAt = 1,
    )

    private companion object {
        const val PASSWORD = "correct horse"
        const val FLOW_NAME = "Backup round trip"
        const val TOKEN = "fake-token-abcdef123456"
        const val PLATE = "FAKE-1234"
        const val STORE_SECRET = "fake-store-secret-987"
        const val GLOBAL_SECRET = "fake-global-secret-654"
    }
}
