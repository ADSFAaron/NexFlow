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
package com.nexflow.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.BuildConfig
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.backup.BackupService
import com.nexflow.data.backup.ConflictChoice
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.store.FlowSecrets
import com.nexflow.data.store.StoreCleanup
import com.nexflow.data.store.StoreSecrets
import com.nexflow.permissions.FlowPermissionChecker
import com.nexflow.trigger.TimeTriggerScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/**
 * Every trigger, condition and action type, with every setting filled in, through each way a flow
 * is kept: the database, an exported file and a backup. What comes back has to be what went in.
 */
@RunWith(AndroidJUnit4::class)
class StepRoundTripTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    private inner class Device {
        val db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        val flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
        private val globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
        private val installs = db.storeInstallDao()
        val service = BackupService(
            context, flows, globals, installs,
            FlowSecrets(StoreSecrets(installs)),
            FlowPermissionChecker(context, TimeTriggerScheduler(context)),
            StoreCleanup(flows, globals, installs),
        )
    }

    private val old = Device()
    private val new = Device()

    @After
    fun tearDown() {
        old.db.close()
        new.db.close()
    }

    @Test
    fun `every step type comes back as it was saved, exported and restored`() = runBlocking {
        val flows = triggerFlows() + conditionFlows() + actionFlows()
        val problems = mutableListOf<String>()

        for ((label, flow) in flows) {
            runCatching {
                old.flows.save(flow)
                val stored = old.flows.getById(flow.id)!!
                if (stored.steps() != flow.steps()) problems += "$label stored as ${stored.steps()}"

                val file = FlowSerializer.encode(FlowExportDocument.of(stored, emptyList()))
                val imported = FlowSerializer.decode(file).getOrThrow().toDomain(forceDisabled = false)
                if (imported.steps() != flow.steps()) problems += "$label exported as ${imported.steps()}"
            }.onFailure { problems += "$label: ${it.message}" }
        }

        val password = "correct horse".toCharArray()
        val backup = old.service.create(password.clone())
        val inspection = new.service.inspect(backup.bytes, password.clone())
        inspection.rejected.forEach { problems += "backup refused ${it.name}: ${it.detail}" }
        new.service.restore(inspection, ConflictChoice.KEEP_BOTH) { it }
        val restored = new.flows.observeAll().first().associateBy { it.id }
        for ((label, flow) in flows) {
            val back = restored[flow.id]
            if (back != null && back.steps() != flow.steps()) problems += "$label restored as ${back.steps()}"
            if (back == null && inspection.rejected.none { it.name == label }) problems += "$label lost by the backup"
        }

        assertEquals("", problems.joinToString("\n"))
    }

    private fun Flow.steps() = Triple(triggers, conditions, actions)

    private fun sample(entry: FlowCatalog.StepEntry): Map<String, String> = entry.keys.mapValues { (_, key) ->
        key.values?.lastOrNull() ?: key.max?.toString() ?: when (key.valueType) {
            FlowCatalog.ValueType.INTEGER -> "7"
            FlowCatalog.ValueType.BOOLEAN -> "true"
            FlowCatalog.ValueType.STRING_ARRAY -> "[\"一\",\"二\"]"
            FlowCatalog.ValueType.STRING -> "文字 \"quoted\" \\ {{v}}\n第二行"
        }
    }

    private fun supported(entries: Map<String, FlowCatalog.StepEntry>, name: String) =
        entries[name]?.takeIf { BuildConfig.FLAVOR in it.flavors }

    private fun triggerFlows() = TriggerType.entries.mapNotNull { type ->
        val entry = supported(FlowCatalog.bundled.triggers, type.name) ?: return@mapNotNull null
        val label = "trigger ${type.name}"
        label to flow(label, triggers = listOf(Trigger(uuid(), type, sample(entry))))
    }

    private fun conditionFlows() = FlowCatalog.bundled.conditions.keys.mapNotNull { name ->
        val entry = supported(FlowCatalog.bundled.conditions, name) ?: return@mapNotNull null
        val label = "condition $name"
        label to flow(label, conditions = listOf(Condition(uuid(), name, sample(entry), negate = true)))
    }

    private fun actionFlows() = ActionType.entries.mapNotNull { type ->
        val entry = supported(FlowCatalog.bundled.actions, type.name) ?: return@mapNotNull null
        fun step(i: Int, of: ActionType, config: Map<String, String> = emptyMap()) = Action(uuid(), of, config, i, true)
        val first = step(0, type, sample(entry))
        val actions = when (type) {
            ActionType.IF_BLOCK -> listOf(first, step(1, ActionType.ELSE_BLOCK), step(2, ActionType.END_IF))
            ActionType.REPEAT_BLOCK -> listOf(first, step(1, ActionType.END_REPEAT))
            ActionType.SHOW_MENU -> listOf(
                first,
                step(1, ActionType.MENU_CASE, mapOf("option" to "一")),
                step(2, ActionType.MENU_CASE, mapOf("option" to "二")),
                step(3, ActionType.END_MENU),
            )
            // Only ever saved as part of the blocks above.
            ActionType.ELSE_BLOCK, ActionType.END_IF, ActionType.END_REPEAT,
            ActionType.MENU_CASE, ActionType.END_MENU -> return@mapNotNull null
            else -> listOf(first)
        }
        val label = "action ${type.name}"
        label to flow(label, actions = actions)
    }

    private fun uuid() = UUID.randomUUID().toString()

    private fun flow(
        name: String,
        triggers: List<Trigger> = emptyList(),
        conditions: List<Condition> = emptyList(),
        actions: List<Action> = emptyList(),
    ): Flow {
        val flow = Flow(
            id = uuid(), schemaVersion = FlowSerializer.CURRENT_SCHEMA_VERSION, name = name, description = "",
            author = null, tags = emptyList(), enabled = false, createdAt = 1_000L, updatedAt = 1_000L,
            triggers = triggers, triggerLogic = TriggerLogic.ANY, conditions = conditions, actions = actions,
            variables = emptyList(),
        )
        val requirements = FlowCatalog.bundled.requirementsFor(flow.toFlowJson())
        return flow.copy(metadata = FlowMetadata(requirements, FlowExecution()))
    }
}
