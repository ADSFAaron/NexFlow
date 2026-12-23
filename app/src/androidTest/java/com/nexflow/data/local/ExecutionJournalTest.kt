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

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.execution.RunControlState
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.core.automation.interpreter.StepReport
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.NexArchive
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.store.FlowSecrets
import com.nexflow.data.toDomain
import com.nexflow.service.ExecutionJournal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ExecutionJournalTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test
    fun restartDistinguishesInterruptedRunsFromUncertainDispatch() = runBlocking {
        withDatabase { db ->
            val repo = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), storesV2 = true)
            val flow = fixture()
            repo.save(flow)
            val second = flow.copy(id = "other-flow")
            repo.save(second)
            val journal = ExecutionJournal(db)
            val readOnly = RunContext(flow)
            val mayHaveDispatched = RunContext(second)
            journal.begin(readOnly, System.currentTimeMillis(), "MANUAL")
            journal.begin(mayHaveDispatched, System.currentTimeMillis(), "MANUAL")
            journal.update(readOnly.id, RunControlState(RunPhase.PAUSED))
            journal.update(mayHaveDispatched.id, RunControlState(RunPhase.RUNNING))
            journal.dispatchIntent(mayHaveDispatched.id, second.actions.single().id)

            ExecutionJournal(db).reconcile()
            val dao = db.runJournalDao()
            assertEquals(RunPhase.INTERRUPTED.name, dao.find(readOnly.id)?.phase)
            val unknown = checkNotNull(dao.find(mayHaveDispatched.id))
            assertEquals(RunPhase.OUTCOME_UNKNOWN.name, unknown.phase)
            assertEquals(second.actions.single().id, unknown.pendingActionId)
            assertEquals(64, unknown.flowRevision.length)
            assertEquals(second.id, FlowSerializer.decodeForVersion(unknown.flowJson, 2).getOrThrow().id)
            repo.delete(second.id)
            assertNull(dao.find(mayHaveDispatched.id))
        }
    }

    @Test
    fun stepEvidenceKeepsTheHeadAndTailAndClearsKnownDispatches() = runBlocking {
        withDatabase { db ->
            val repo = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), storesV2 = true)
            val flow = fixture()
            repo.save(flow)
            val run = RunContext(flow)
            val journal = ExecutionJournal(db)
            journal.begin(run, System.currentTimeMillis(), "MANUAL")
            val action = flow.actions.single()
            val report = StepReport(action.id, action.type, 0, 0, ExecutionStatus.SUCCESS)
            repeat(203) { seq ->
                journal.dispatchIntent(run.id, action.id)
                journal.step(run.id, seq, report.copy(iteration = seq))
            }
            val dao = db.runJournalDao()
            val steps = dao.steps(run.id)
            assertEquals((0..99).toList() + (103..202).toList(), steps.map { it.seq })
            assertNotNull(dao.find(run.id))
            assertNull(dao.find(run.id)?.pendingActionId)
            journal.finish(run.id, RunPhase.SUCCEEDED, null)
            ExecutionJournal(db).reconcile()
            assertEquals(RunPhase.SUCCEEDED.name, dao.find(run.id)?.phase)
        }
    }

    @Test
    fun theSavedCopyOfTheFlowHasNoCredentials() = runBlocking {
        withDatabase { db ->
            val repo = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), storesV2 = true)
            val base = fixture()
            val request = Action(
                "request", ActionType.HTTP_REQUEST,
                mapOf("url" to "https://example.com", "headers" to "Authorization: fixture-credential"), 1, true,
            )
            val flow = base.copy(actions = base.actions + request)
            repo.save(flow)
            val journal = ExecutionJournal(db)
            val run = RunContext(flow)

            journal.begin(run, System.currentTimeMillis(), "MANUAL", FlowSecrets.derive(flow))

            val saved = checkNotNull(db.runJournalDao().find(run.id)).flowJson
            assertTrue("https://example.com" in saved)
            assertFalse("fixture-credential" in saved)
        }
    }

    @Test
    fun diagnosticUsesTheFrozenFlowAndExcludesRuntimeErrorArguments() = runBlocking {
        withDatabase { db ->
            val repo = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), storesV2 = true)
            val flow = fixture()
            repo.save(flow)
            val journal = ExecutionJournal(db)
            val run = RunContext(flow)
            journal.begin(run, System.currentTimeMillis(), "MANUAL")
            assertNull(journal.diagnostic(run.id))

            val action = flow.actions.single()
            val error = LogText.of("fixture_failure", "runtime-value-should-stay-local")
            journal.step(run.id, 0, StepReport(action.id, action.type, 0, 0, ExecutionStatus.FAIL, errorMessage = error))
            journal.finish(run.id, RunPhase.FAILED, error)
            repo.save(flow.copy(name = "Modified after run"))

            val snapshot = checkNotNull(journal.diagnostic(run.id))
            val root = instrumentation.targetContext.cacheDir
            val file = File.createTempFile("fixture-", ".nexdiag.zip", root)
            try {
                snapshot.write(file)
                NexArchive.verify(file, root).use { verified ->
                    assertEquals(NexArchiveKind.DIAGNOSTIC, verified.manifest.kind)
                    assertEquals(flow.name, verified.flow.name)
                    assertEquals(snapshot.entries.getValue("flow.json"), verified.file("flow.json").readText())
                    val runJson = verified.file("run.json").readText()
                    val steps = verified.file("steps.jsonl").readText()
                    assertTrue("fixture_failure" in runJson && "fixture_failure" in steps)
                    assertFalse("runtime-value-should-stay-local" in runJson || "runtime-value-should-stay-local" in steps)
                }
            } finally {
                file.delete()
            }
        }
    }

    private fun fixture() = instrumentation.context.assets
        .open("flows/v2-ui-tap-needs-binding.flow").use(FlowSerializer::readDocument)
        .let { FlowSerializer.decodeForVersion(it, 2).getOrThrow().toDomain() }

    private suspend fun withDatabase(test: suspend (NexFlowDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(instrumentation.targetContext, NexFlowDatabase::class.java).build()
        try {
            test(db)
        } finally {
            db.close()
        }
    }
}
