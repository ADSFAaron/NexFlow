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
package com.nexflow.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.RecordedNode
import com.nexflow.core.flowschema.RecordedStep
import com.nexflow.core.flowschema.RecordingFlowBuilder
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.saveRunAnswers
import com.nexflow.data.toDomain
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A recorded flow through the real Room store: what the device keeps must still ask on run,
 * after saving, after answering, and after a reload. Found on the phone, where the asked-for
 * variable came back as a plain one.
 */
@RunWith(AndroidJUnit4::class)
class RecordedFlowStorageTest {
    private lateinit var db: NexFlowDatabase
    private lateinit var repository: FlowRepositoryImpl
    private var n = 0
    private fun uuid() = "00000000-0000-4000-8000-%012d".format(n++)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        repository = FlowRepositoryImpl(
            db, db.flowDao(), db.executionLogDao(), db.executionStepDao(),
            FlowSerializer.CURRENT_SCHEMA_VERSION, includeV2Drafts = true,
        )
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun askOnRunSurvivesStorageAnswersAndReload() = runBlocking {
        val chrome = "com.android.chrome"
        val json = RecordingFlowBuilder.build(
            listOf(
                RecordedStep.Start(chrome, "https://example.com/"),
                RecordedStep.SetText(chrome, RecordedNode(resourceId = "PlateNumber", hint = "輸入車牌號碼"), "ABC-1234"),
                RecordedStep.Tap(chrome, RecordedNode(resourceId = "NextButton", text = "下一步")),
            ),
            uuid(), "r", "2026-12-02T08:00:00Z", "1.8.0", emptySet(), ::uuid,
        )
        assertTrue(repository.insertIfAbsent(json.toDomain()))

        val stored = repository.getById(json.id)!!.variables.single()
        assertTrue("inserted", stored.askOnRun)
        assertEquals("輸入車牌號碼", stored.prompt)

        repository.saveRunAnswers(json.id, mapOf("PlateNumber" to "XYZ-9"))
        val answered = repository.getById(json.id)!!.variables.single()
        assertEquals("XYZ-9", answered.defaultValue)
        assertTrue("after answering", answered.askOnRun)
        assertEquals("輸入車牌號碼", answered.prompt)
    }
}
