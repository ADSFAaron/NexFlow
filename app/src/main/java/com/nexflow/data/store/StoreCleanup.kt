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

import com.nexflow.core.automation.model.Flow as AutomationFlow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What deleting a store-installed flow can take with it (docs/flow-store/DESIGN.md, "刪除流程"):
 * the global variables its install created, offered for deletion only when no other flow reads or
 * writes them. A variable another flow uses, or one the user made themselves, is never offered.
 */
@Singleton
class StoreCleanup @Inject constructor(
    private val flows: FlowRepository,
    private val globals: GlobalVariableRepository,
    private val installs: StoreInstallDao,
) {
    /** The globals installed with [flowId] that nothing else uses; empty for a flow not from the store. */
    suspend fun ownedVariables(flowId: String): List<GlobalVariable> {
        val record = installs.find(flowId) ?: return emptyList()
        val prefix = StoreInstaller.globalPrefix(record.slug, record.installSeq) + "__"
        val others = flows.observeAll().first().filter { it.id != flowId }
        return globals.observeAll().first()
            .filter { it.name.startsWith(prefix) }
            .filter { variable -> others.none { uses(it, variable.name) } }
    }

    /** Ids of the flows that came from the store, to know which swipe-to-delete needs asking. */
    val installedFlowIds: Flow<Set<String>> = installs.observeAll().map { rows -> rows.map { it.flowId }.toSet() }

    /**
     * The install record of [flowId], taken before the flow is deleted: the record goes with the
     * flow (foreign key), so an undo has to put it back or the restored flow forgets where it came from.
     */
    suspend fun recordOf(flowId: String): StoreInstallEntity? = installs.find(flowId)

    /** True when the store withdrew [flowId] as unsafe: switching it back on needs the confirmation on its page. */
    suspend fun isWithdrawnAsUnsafe(flowId: String): Boolean =
        installs.find(flowId)?.revokedReason == StoreRevocationChecker.MALICIOUS

    suspend fun restoreRecord(record: StoreInstallEntity) = installs.upsert(record)

    suspend fun delete(variables: List<GlobalVariable>) = variables.forEach { globals.delete(it.name) }

    /** The undo of [delete]: the variables come back with the values they had. */
    suspend fun restore(variables: List<GlobalVariable>) = variables.forEach { globals.save(it) }

    companion object {
        /** True when [flow] reads (`{{g:x}}`) or writes (`g:x` as a target) the global [name]. */
        internal fun uses(flow: AutomationFlow, name: String): Boolean {
            val reference = Regex("g:\\s*" + Regex.escape(name) + "(?![A-Za-z0-9_])")
            val values = flow.triggers.flatMap { it.config.values } +
                flow.conditions.flatMap { it.config.values } +
                flow.actions.flatMap { it.config.values }
            return values.any { reference.containsMatchIn(it) }
        }
    }
}
