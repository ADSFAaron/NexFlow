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

import com.nexflow.BuildConfig
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.ValidationError
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.toDomain
import com.nexflow.data.toFlowJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import javax.inject.Inject
import javax.inject.Singleton
import com.nexflow.core.automation.model.Flow as AutomationFlow

/**
 * Brings an installed store flow to a newer version, and back (docs/flow-store/DESIGN.md, P4).
 *
 * Both write over the *same* flow row with [FlowRepository.save] (an upsert), never delete and
 * re-insert: a delete would cascade away the flow's execution history.
 *
 * An update only ever replaces a flow the user has not touched. A touched one is reported as
 * [UpdateResult.Modified] and left exactly as it is; the caller offers "install as a new copy"
 * (a plain [StoreInstaller.install]) or "keep mine".
 */
@Singleton
class StoreUpdater @Inject constructor(
    private val flows: FlowRepository,
    private val globals: GlobalVariableRepository,
    private val installs: StoreInstallDao,
) {
    sealed interface UpdateResult {
        /** @param disabledForChange the new version does something differently, so it was switched off. */
        data class Updated(val flowId: String, val disabledForChange: Boolean) : UpdateResult
        data class Refused(val error: StoreInstallError) : UpdateResult

        /** The user changed this flow; nothing was written. */
        data object Modified : UpdateResult
        data object NotInstalled : UpdateResult
    }

    sealed interface RestoreResult {
        data class Restored(val flowId: String, val version: Int) : RestoreResult
        data object NothingToRestore : RestoreResult
        data object NotInstalled : RestoreResult
    }

    /** A flow as it was at one store version: enough to put it back exactly. */
    @Serializable
    data class Snapshot(
        val version: Int,
        val flow: FlowJson,
        val setupValues: Map<String, String>,
        val secretIds: String,
        val fingerprint: String,
        val setupTargets: String? = null,
    )

    /** True when the user changed [flowId] beyond its setup answers. Null when it is not a store flow. */
    suspend fun isModified(flowId: String): Boolean? {
        val install = installs.find(flowId) ?: return null
        val current = flows.getById(flowId) ?: return null
        return isModified(install, current)
    }

    suspend fun update(
        flowId: String,
        meta: StoreMeta,
        flow: FlowJson,
        /** Answers for setup fields the new version added; the ones already answered are kept. */
        newSetupValues: Map<String, String> = emptyMap(),
        text: StoreMeta.Text? = null,
    ): UpdateResult {
        val install = installs.find(flowId) ?: return UpdateResult.NotInstalled
        val current = flows.getById(flowId) ?: return UpdateResult.NotInstalled
        if (isModified(install, current, meta)) return UpdateResult.Modified

        val oldTargets = targetsOf(install) ?: legacyTargets(install, meta)
        val stored = answersNow(install, meta, flow, current.toFlowJson(), oldTargets) ?: return UpdateResult.Modified
        val values = stored.filterKeys { id -> meta.setup.any { it.id == id } } + newSetupValues
        val prepared = when (val p = StoreInstaller.prepare(meta, flow, values, install.installSeq, flowId, text)) {
            is StoreInstaller.Prepared.Ready -> p.flow
            is StoreInstaller.Prepared.Refused -> return UpdateResult.Refused(p.error)
        }
        val problems = FlowSchemaValidator.validate(
            prepared, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME,
        ).filter { it.severity == ValidationError.Severity.ERROR }
        if (problems.isNotEmpty()) {
            return UpdateResult.Refused(StoreInstallError.Invalid(problems.map { "${it.field}: ${it.message}" }))
        }

        val newTargets = StoreInstaller.targetsIn(meta, flow)
        val incoming = prepared.toDomain(forceDisabled = false)
        // Both as a stored flow reads, so that only a real difference shows.
        val changed = behaviourChanged(
            old = StoreInstaller.blankSetup(current.toFlowJson(), oldTargets),
            new = StoreInstaller.blankSetup(incoming.toFlowJson(), newTargets),
        )
        val domain = incoming.copy(
            enabled = current.enabled && !changed,
            createdAt = current.createdAt,
        )
        val existingGlobals = globals.currentValues().keys
        prepared.globalVariables.filter { it.name !in existingGlobals }.forEach { g ->
            globals.save(
                GlobalVariable(
                    name = g.name,
                    type = VariableType.entries.find { it.name == g.type } ?: VariableType.STRING,
                    defaultValue = g.defaultValue,
                    currentValue = g.defaultValue,
                ),
            )
        }
        val secretIds = StoreJson.json.encodeToString(
            StoreInstaller.SECRET_IDS, meta.setup.filter { it.secret }.map { it.id },
        )
        flows.save(domain)
        installs.upsert(
            install.copy(
                version = meta.version,
                setupValues = StoreJson.json.encodeToString(
                    SETUP_VALUES, values.filterKeys { id -> meta.setup.any { it.id == id } },
                ),
                secretIds = secretIds,
                contentFingerprint = StoreInstaller.fingerprintOf(domain.toFlowJson(), newTargets),
                setupTargets = StoreJson.json.encodeToString(StoreInstaller.TARGETS, newTargets),
                previousFlowJson = StoreJson.json.encodeToString(Snapshot.serializer(), snapshotOf(install, current)),
            ),
        )
        return UpdateResult.Updated(flowId, disabledForChange = current.enabled && changed)
    }

    enum class Restorable { UNDO, REDO }

    /** Puts back the state before the last update. Doing it again goes forward again. */
    suspend fun restore(flowId: String): RestoreResult {
        val install = installs.find(flowId) ?: return RestoreResult.NotInstalled
        val current = flows.getById(flowId) ?: return RestoreResult.NotInstalled
        val snapshot = snapshotOrNull(install) ?: return RestoreResult.NothingToRestore

        val domain = snapshot.flow.copy(id = flowId).toDomain(forceDisabled = false).copy(
            enabled = current.enabled,
            createdAt = current.createdAt,
        )
        val existingGlobals = globals.currentValues().keys
        snapshot.flow.globalVariables.filter { it.name !in existingGlobals }.forEach { g ->
            globals.save(
                GlobalVariable(
                    name = g.name,
                    type = VariableType.entries.find { it.name == g.type } ?: VariableType.STRING,
                    defaultValue = g.defaultValue,
                    currentValue = g.defaultValue,
                ),
            )
        }
        flows.save(domain)
        installs.upsert(
            install.copy(
                version = snapshot.version,
                setupValues = StoreJson.json.encodeToString(SETUP_VALUES, snapshot.setupValues),
                secretIds = snapshot.secretIds,
                contentFingerprint = snapshot.fingerprint,
                setupTargets = snapshot.setupTargets,
                previousFlowJson = StoreJson.json.encodeToString(Snapshot.serializer(), snapshotOf(install, current)),
            ),
        )
        return RestoreResult.Restored(flowId, snapshot.version)
    }

    /**
     * Whether [current] differs from what [install] recorded. A copy installed by 1.9.0 recorded no
     * targets, so they come from [meta] (the same setup ids point at the same fields). That 1.9.0
     * hash also covered the flow's declared globals, which the stored flow no longer carries, so a
     * copy of a flow that declares globals still reads as modified. That only ever means "ask
     * first", never "overwrite".
     */
    private fun isModified(install: StoreInstallEntity, current: AutomationFlow, meta: StoreMeta? = null): Boolean {
        val targets = targetsOf(install) ?: meta?.let { legacyTargets(install, it) } ?: emptyList()
        return StoreInstaller.fingerprintOf(current.toFlowJson(), targets) != install.contentFingerprint
    }

    /**
     * The setup answers as the flow has them now, which is not what was typed at install when the
     * user changed one in the editor since: an update that went by the record would undo that.
     *
     * Null when the flow holds something an answer cannot carry over (emptied, a variable, or two
     * different texts where there was one answer); the caller then asks, as for any other edit.
     */
    private fun answersNow(
        install: StoreInstallEntity,
        meta: StoreMeta,
        flow: FlowJson,
        current: FlowJson,
        oldTargets: List<SetupField.Target>,
    ): Map<String, String>? = decodeValues(install.setupValues).mapValues { (id, recorded) ->
        val field = meta.setup.find { it.id == id } ?: return@mapValues recorded
        val now = StoreInstaller.placesOf(field, flow).filter { it in oldTargets }
            .mapNotNull { StoreInstaller.valueAt(current, it) }.distinct()
        when {
            // The new version has the field somewhere else, or it was never filled in.
            now.isEmpty() || recorded.isBlank() && now.all(String::isBlank) -> recorded
            now.size > 1 || now.single().isBlank() || "{{" in now.single() -> return null
            else -> now.single()
        }
    }

    /** The targets of the setup fields this copy was answered for, found in the store's current [meta]. */
    private fun legacyTargets(install: StoreInstallEntity, meta: StoreMeta): List<SetupField.Target> {
        val answered = decodeValues(install.setupValues).keys
        return meta.setup.filter { it.id in answered }.map { it.target }
    }

    private fun snapshotOf(install: StoreInstallEntity, current: AutomationFlow) = Snapshot(
        version = install.version,
        flow = current.toFlowJson(),
        setupValues = decodeValues(install.setupValues),
        secretIds = install.secretIds,
        fingerprint = install.contentFingerprint,
        setupTargets = install.setupTargets,
    )

    companion object {
        private val SETUP_VALUES = MapSerializer(String.serializer(), String.serializer())

        private fun decodeValues(json: String): Map<String, String> =
            runCatching { StoreJson.json.decodeFromString(SETUP_VALUES, json) }.getOrDefault(emptyMap())

        /** The answers the user gave when this copy was installed (or last updated). */
        fun setupValuesOf(install: StoreInstallEntity): Map<String, String> = decodeValues(install.setupValues)

        /** Null when the copy predates the column and the targets are unknown. */
        private fun targetsOf(install: StoreInstallEntity): List<SetupField.Target>? =
            install.setupTargets?.let {
                runCatching { StoreJson.json.decodeFromString(StoreInstaller.TARGETS, it) }.getOrNull()
            }

        private fun snapshotOrNull(install: StoreInstallEntity): Snapshot? =
            install.previousFlowJson?.let {
                runCatching { StoreJson.json.decodeFromString(Snapshot.serializer(), it) }.getOrNull()
            }

        /** What [restore] would do now: undo the last update, or, once undone, put it back. Null when there is neither. */
        fun restorable(install: StoreInstallEntity): Restorable? = snapshotOrNull(install)?.let {
            if (it.version < install.version) Restorable.UNDO else Restorable.REDO
        }

        /** Setup fields the installed copy was never asked about: the new version added them. */
        fun newFields(install: StoreInstallEntity, meta: StoreMeta): List<SetupField> {
            val answered = decodeValues(install.setupValues).keys
            return meta.setup.filter { it.id !in answered }
        }

        /**
         * Whether [new] does anything differently from [old]: a trigger, condition, step or variable,
         * or a setting of one. Telling harmless changes apart does not work, since another address, a
         * new value fed into a request or a dropped condition each let a flow do more with no new kind
         * of step. Its name and description are not behaviour. The caller blanks the setup answers,
         * which are the user's and not the author's change.
         */
        fun behaviourChanged(old: FlowJson, new: FlowJson): Boolean = behaviour(old) != behaviour(new)

        private fun behaviour(flow: FlowJson) = flow.copy(
            id = "", name = "", description = "", author = null, icon = null, iconColor = null,
            tags = emptyList(), enabled = false, createdAt = "", updatedAt = "", globalVariables = emptyList(),
        )
    }
}
