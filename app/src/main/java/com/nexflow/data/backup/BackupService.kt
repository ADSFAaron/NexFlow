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
import android.util.Base64
import androidx.core.net.toUri
import com.nexflow.BuildConfig
import com.nexflow.core.automation.interpreter.ExpressionEvaluator
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.BackupCodec
import com.nexflow.core.flowschema.BackupDocument
import com.nexflow.core.flowschema.BackupFile
import com.nexflow.core.flowschema.BackupFlow
import com.nexflow.core.flowschema.BackupGlobal
import com.nexflow.core.flowschema.BackupStoreInstall
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.LegacyFlowUpgrade
import com.nexflow.core.flowschema.StoreRisk
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.core.flowschema.ValidationError
import com.nexflow.core.flowschema.backupContent
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.FlowExportDocument
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.onOneLine
import com.nexflow.data.store.FlowSecrets
import com.nexflow.data.store.SecretMask
import com.nexflow.data.store.StoreCleanup
import com.nexflow.data.store.StoreSecrets
import com.nexflow.data.supportsUiSteps
import com.nexflow.data.toDomain
import com.nexflow.data.webHost
import com.nexflow.executor.SafeIntents
import com.nexflow.executor.VolumeActionExecutor
import com.nexflow.permissions.FlowPermissionChecker
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** A backup ready to be written, and what [BackupService.create] had to leave out. */
class CreatedBackup(val bytes: ByteArray, val flowCount: Int, val failed: List<String>, val fingerprint: String)

/** What in a flow this build cannot use. */
sealed interface RejectReason {
    data object ScreenSteps : RejectReason

    /** @param number from 1, as the editor shows it. */
    data class Step(val number: Int, val actionType: String) : RejectReason

    data object Other : RejectReason
}

/**
 * A flow in a backup that cannot be restored on this build.
 *
 * @param detail the validator's or decoder's own wording: English, for whoever wrote the file.
 */
data class RejectedBackupFlow(val name: String, val reason: RejectReason, val detail: String)

private class UnusableFlow(val reason: RejectReason, detail: String) : IllegalArgumentException(detail)

/** One restorable flow of a backup, and what the device already has under its id. */
class BackupCandidate(
    val flow: Flow,
    val wasEnabled: Boolean,
    val storeInstall: BackupStoreInstall?,
    val match: Match,
    /** What the device calls the flow this one differs from. */
    val existingName: String? = null,
) {
    enum class Match { NEW, IDENTICAL, DIFFERENT }
}

class BackupInspection(
    val document: BackupDocument,
    val candidates: List<BackupCandidate>,
    val rejected: List<RejectedBackupFlow>,
) {
    fun count(match: BackupCandidate.Match) = candidates.count { it.match == match }
}

enum class ConflictChoice { KEEP_BOTH, REPLACE }

/** A step that reaches outside the app: what it is and, where the step says, to whom. */
data class FlowRisk(val type: ActionType, val destination: String?)

/** A restored flow that was on when backed up, with what to know before switching it on. */
data class EnableCandidate(val id: String, val name: String, val risks: List<FlowRisk>)

/** @param enableable restored flows that were on when the backup was made. All are off now. */
data class RestoreOutcome(val restored: Int, val skipped: Int, val enableable: List<EnableCandidate>)

data class EnableOutcome(val enabled: Int, val needAttention: Int)

/**
 * Writes and reads full backups (docs/plans/BACKUP.md).
 *
 * A restored flow is always off: a backup file may come from anyone, and nothing in it may start
 * sending messages by being opened. The user switches the previously enabled ones on afterwards.
 */
@Singleton
class BackupService @Inject constructor(
    @ApplicationContext private val context: Context,
    private val flows: FlowRepository,
    private val globals: GlobalVariableRepository,
    private val installs: StoreInstallDao,
    private val flowSecrets: FlowSecrets,
    private val permissions: FlowPermissionChecker,
    private val storeCleanup: StoreCleanup,
) {
    /** With no [password] the file is readable by anyone, so secrets and asked-for answers are left out. */
    suspend fun create(password: CharArray?): CreatedBackup = withContext(Dispatchers.Default) {
        val secrets = password != null
        val all = flows.observeAll().first()
        val variables = globals.observeAll().first()
        val failed = mutableListOf<String>()
        var mask = SecretMask.NONE
        val entries = all.mapNotNull { flow ->
            runCatching {
                val flowMask = if (secrets) SecretMask.NONE else flowSecrets.maskFor(flow)
                mask += flowMask
                BackupFlow(
                    flow = encode(flow, variables, flowMask, secrets),
                    storeInstall = installs.find(flow.id)?.toBackup(secrets),
                )
            }.getOrElse {
                failed += flow.name
                null
            }
        }
        val document = BackupDocument(
            createdAt = Instant.now().toString(),
            appVersion = BuildConfig.VERSION_NAME,
            secretsIncluded = secrets,
            flows = entries,
            globals = backupGlobals(variables, all, mask, secrets),
            files = wallpapers(all),
        )
        CreatedBackup(BackupCodec.encode(document, password), entries.size, failed, fingerprint(all, variables))
    }

    suspend fun hasFlows(): Boolean = flows.observeAll().first().isNotEmpty()

    /**
     * Changes when a flow is added, removed, edited or switched on or off, and when a global is added,
     * removed or edited: "has anything changed since the backup". The value a global has right now is
     * left out: flows write those all day, and the reminder would never be quiet.
     */
    suspend fun currentFingerprint(): String =
        fingerprint(flows.observeAll().first(), globals.observeAll().first())

    suspend fun inspect(bytes: ByteArray, password: CharArray?): BackupInspection = withContext(Dispatchers.Default) {
        val document = BackupCodec.decode(bytes, password)
        val variables = globals.observeAll().first()
        val rejected = mutableListOf<RejectedBackupFlow>()
        val candidates = document.flows.mapNotNull { entry ->
            val name = (entry.flow["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty().onOneLine()
            runCatching { candidate(entry, variables, document.secretsIncluded) }.getOrElse { error ->
                rejected += RejectedBackupFlow(
                    name,
                    (error as? UnusableFlow)?.reason ?: RejectReason.Other,
                    error.message.orEmpty().onOneLine().take(MAX_DETAIL_LENGTH),
                )
                null
            }
        }
        BackupInspection(document, candidates.distinctBy { it.flow.id }, rejected)
    }

    /** @param copyName the name of a flow kept beside the one it differs from. */
    suspend fun restore(
        inspection: BackupInspection,
        choice: ConflictChoice,
        copyName: (String) -> String,
    ): RestoreOutcome = withContext(Dispatchers.Default) {
        restoreFiles(inspection.document.files)
        restoreGlobals(inspection.document.globals)
        var restored = 0
        var skipped = 0
        val enableable = mutableListOf<Flow>()
        for (candidate in inspection.candidates) {
            var flow = candidate.flow
            var record = candidate.storeInstall
            when (candidate.match) {
                BackupCandidate.Match.IDENTICAL -> {
                    skipped++
                    continue
                }
                BackupCandidate.Match.NEW -> flow = insert(flow)
                BackupCandidate.Match.DIFFERENT -> when (choice) {
                    ConflictChoice.REPLACE -> flows.save(flow)
                    ConflictChoice.KEEP_BOTH -> {
                        flow = insert(flow.copy(id = UUID.randomUUID().toString(), name = copyName(flow.name)))
                        // A second copy of the same store flow: its own number, so deleting it
                        // never offers to take the first copy's variables with it.
                        record = record?.let { it.copy(installSeq = installs.maxInstallSeq(it.slug) + 1) }
                    }
                }
            }
            record?.let { installs.upsert(it.toEntity(flow.id)) }
            restored++
            if (candidate.wasEnabled) enableable += flow
        }
        RestoreOutcome(restored, skipped, toEnable(enableable, inspection.candidates.map { it.flow }))
    }

    /**
     * The file says which flows were on, and it may come from anyone: each is shown with what it
     * sends and where before the user switches it on. Those that reach outside come first.
     */
    private suspend fun toEnable(enableable: List<Flow>, restored: List<Flow>): List<EnableCandidate> {
        val globalValues = globals.currentValues().mapKeys { FlowInterpreter.GLOBAL_PREFIX + it.key }
        // A value a step overwrites would name one destination here and use another when it runs.
        val written = restored.flatMap { it.actions }
            .flatMap { action -> action.config.filterKeys { it in VARIABLE_TARGET_KEYS }.values }
            .map { it.trim() }
            .toSet()
        // A step that only names its target when it runs could overwrite any of them.
        val anyWritten = written.any { "{{" in it }
        return enableable.map { flow ->
            val values = (globalValues + flow.variables.filterNot { it.askOnRun }.associate { it.name to it.defaultValue })
                .filter { (name, value) ->
                    !anyWritten && value.isNotBlank() && name !in written && !setByTheRun(name)
                }
            val credentials = credentialVariables(flow)
            val shown = values.filterKeys { !FlowSecrets.isSecretName(it) && it !in credentials }
            val risks = flow.actions.sortedBy { it.order }
                .filter { it.enabled && (it.type.name in StoreRisk.HIGH_RISK || it.type in ALSO_SHOWN || opensLink(it)) }
                .map { FlowRisk(it.type, destination(it, values, shown)?.onOneLine()) }
                .distinct()
            EnableCandidate(flow.id, flow.name.onOneLine(), risks)
        }.sortedBy { it.risks.isEmpty() }
    }

    /** A declared default under one of these names says nothing about what the run will put there. */
    private fun setByTheRun(name: String) =
        name.startsWith(FlowInterpreter.TRIGGER_PREFIX) || name.startsWith("__")

    /**
     * A number or a host is where data goes, never a credential, so [values] fills it even from a
     * variable named like one. Text that may carry a credential is filled from [shown] only.
     */
    private fun destination(action: Action, values: Map<String, String>, shown: Map<String, String>): String? {
        fun text(key: String) = action.config[key]?.takeIf { it.isNotBlank() }
        fun filled(key: String, from: Map<String, String>) =
            text(key)?.let { ExpressionEvaluator.interpolate(it, from) }

        // The host alone when it is certain what it is, otherwise the whole address.
        fun host(key: String = "url", parse: (String) -> String?): String? = text(key)?.let { raw ->
            webHost(ExpressionEvaluator.interpolate(raw, values), parse)
                ?: ExpressionEvaluator.interpolate(raw, shown)
        }
        return when (action.type) {
            ActionType.SEND_SMS, ActionType.CALL_PHONE -> filled("number", values)
            // Each read by the parser that will be given the address when the step runs.
            ActionType.HTTP_REQUEST -> host { URLBuilder().takeFrom(it).host }
            ActionType.OPEN_URL -> host { it.toUri().host }
            ActionType.NOTIFICATION -> host("tap_url") { it.toUri().host }
            ActionType.WRITE_FILE -> filled("path", shown)
            ActionType.LAUNCH_SHORTCUT -> text("intent_uri")?.let(::shortcutTarget)
            else -> null
        }
    }

    /** A notification is only worth listing when tapping it goes somewhere. A variable may decide that. */
    private fun opensLink(action: Action): Boolean {
        if (action.type != ActionType.NOTIFICATION || action.config["tap_url"].isNullOrBlank()) return false
        // Read the way the executor reads it.
        val tap = action.config["tap_action"].orEmpty().trim().uppercase()
        return tap == "OPEN_URL" || "{{" in tap
    }

    /** What a shortcut opens: its address, else the app it starts, else its action. */
    private fun shortcutTarget(uri: String): String {
        val intent = (SafeIntents.parse(context, uri) as? SafeIntents.Parsed.Ok)?.intent ?: return uri
        val data = intent.dataString
        return data?.let { webHost(it) { url -> url.toUri().host } ?: it }
            ?: intent.component?.packageName ?: intent.`package` ?: intent.action ?: uri
    }

    /** Switches on what can run as it is. The rest keep their switch off, to be turned on one by one. */
    suspend fun enable(ids: List<String>): EnableOutcome {
        var enabled = 0
        var needAttention = 0
        for (id in ids) {
            val flow = flows.getById(id) ?: continue
            if (storeCleanup.isWithdrawnAsUnsafe(id) || permissions.missingPermissions(flow).isNotEmpty()) {
                needAttention++
            } else {
                flows.setEnabled(id, true)
                enabled++
            }
        }
        return EnableOutcome(enabled, needAttention)
    }

    private fun encode(flow: Flow, variables: List<GlobalVariable>, mask: SecretMask, secrets: Boolean): JsonObject {
        val export = FlowExportDocument.of(flow, variables, mask, keepAnswers = secrets)
        val document = if (secrets) export else export.withoutCredentials(credentialVariables(flow))
        return Json.encodeToJsonElement(FlowJson.serializer(), document).jsonObject
    }

    /**
     * A `.flow` export keeps the defaults of the globals a flow declares; a backup without a password
     * must not. Its own list of globals already carries the ones that are not secret.
     */
    private fun FlowJson.withoutCredentials(names: Set<String>): FlowJson = copy(
        globalVariables = globalVariables.map { it.copy(defaultValue = "") },
        variables = variables.map {
            if (it.name in names && it.type == "STRING") it.copy(defaultValue = JsonPrimitive("")) else it
        },
    )

    private suspend fun candidate(entry: BackupFlow, variables: List<GlobalVariable>, secrets: Boolean): BackupCandidate {
        val decoded = FlowSerializer.decode(localPaths(entry.flow).toString()).getOrThrow()
        // What the file needs is worked out again here: the version a flow asks for moves with
        // releases, and a backup made before one must still restore after it.
        val current = decoded.copy(
            actions = decoded.actions.map {
                LegacyFlowUpgrade.replaceRetiredFields(it, { stream -> VolumeActionExecutor.maxVolume(context, stream) })
            },
        )
        val derived = FlowCatalog.bundled.requirementsFor(current)
        val json = current.copy(requirements = derived)
        if (!supportsUiSteps && json.actions.any { V2Actions.contains(it.type) }) {
            throw UnusableFlow(RejectReason.ScreenSteps, "")
        }
        // "UNKNOWN" is a condition the MacroDroid converter could not map. It is kept, and the
        // engine refuses to run it, so it is not a reason to lose the flow.
        val checked = json.copy(conditions = json.conditions.filter { it.type != UNKNOWN_CONDITION })
        val error = FlowSchemaValidator.validate(checked, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME)
            .firstOrNull { it.isError && !it.editorCanSave }
        if (error != null) {
            val step = STEP_FIELD.find(error.field)?.groupValues?.get(1)?.toIntOrNull()
            val reason = step?.let { index ->
                json.actions.getOrNull(index)?.let { RejectReason.Step(index + 1, it.type) }
            }
            throw UnusableFlow(reason ?: RejectReason.Other, "${error.field}: ${error.message}")
        }

        val domain = json.toDomain(forceDisabled = true)
        val flow = domain.copy(updatedAt = epoch(json.updatedAt) ?: domain.updatedAt)
        val existing = flows.getById(flow.id)
        val match = when {
            existing == null -> BackupCandidate.Match.NEW
            sameContent(existing, variables, json, secrets) -> BackupCandidate.Match.IDENTICAL
            else -> BackupCandidate.Match.DIFFERENT
        }
        return BackupCandidate(
            flow,
            wasEnabled = decoded.enabled,
            storeInstall = entry.storeInstall,
            match = match,
            existingName = existing?.name,
        )
    }

    /** [existing] is written the way the backup was, so blanked secrets do not read as a change. */
    private suspend fun sameContent(
        existing: Flow,
        variables: List<GlobalVariable>,
        backup: FlowJson,
        secrets: Boolean,
    ): Boolean = runCatching {
        val mask = if (secrets) SecretMask.NONE else flowSecrets.maskFor(existing)
        val mine = FlowSerializer.decode(encode(existing, variables, mask, secrets).toString()).getOrThrow()
        mine.backupContent() == backup.backupContent()
    }.getOrDefault(false)

    private suspend fun insert(flow: Flow): Flow {
        var candidate = flow
        while (!flows.insertIfAbsent(candidate)) candidate = candidate.copy(id = UUID.randomUUID().toString())
        return candidate
    }

    private fun backupGlobals(
        variables: List<GlobalVariable>,
        all: List<Flow>,
        mask: SecretMask,
        secrets: Boolean,
    ): List<BackupGlobal> {
        val private = if (secrets) emptySet() else all.flatMap(::credentialVariables).toSet()
        return variables.map { v ->
            val hidden = !secrets &&
                (FlowInterpreter.GLOBAL_PREFIX + v.name in private || FlowSecrets.isSecretName(v.name))
            BackupGlobal(
                name = v.name,
                type = v.type.name,
                defaultValue = if (hidden) "" else mask.blank(v.defaultValue),
                currentValue = if (hidden) null else mask.blank(v.currentValue),
            )
        }
    }

    /** The variables [flow] puts where a credential goes: their values are credentials whatever they are called. */
    private fun credentialVariables(flow: Flow): Set<String> =
        (flow.triggers + flow.conditions + flow.actions)
            .flatMap(FlowSecrets::credentialTexts)
            .flatMap(ExpressionEvaluator::references)
            .map { it.replace(SPACED_GLOBAL, FlowInterpreter.GLOBAL_PREFIX) }
            .toSet()

    private suspend fun restoreGlobals(backup: List<BackupGlobal>) {
        val existing = globals.currentValues().keys.toMutableSet()
        for (global in backup) {
            val type = VariableType.entries.firstOrNull { it.name == global.type } ?: continue
            if (!existing.add(global.name)) continue
            globals.save(
                GlobalVariable(
                    name = global.name,
                    type = type,
                    defaultValue = global.defaultValue,
                    currentValue = global.currentValue ?: global.defaultValue,
                ),
            )
        }
    }

    private val wallpaperDir get() = File(context.filesDir, WALLPAPERS)

    private fun wallpapers(all: List<Flow>): List<BackupFile> =
        all.flatMap { it.actions }
            .flatMap { it.configJson.values }
            .mapNotNull { (it as? JsonPrimitive)?.content }
            .filter { it.startsWith(wallpaperDir.path + "/") }
            .map { File(it).name }
            .distinct()
            .mapNotNull { name ->
                val file = File(wallpaperDir, name)
                if (!WALLPAPER_NAME.matches(name) || !file.isFile) return@mapNotNull null
                BackupFile(name, Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
            }

    private fun restoreFiles(files: List<BackupFile>) {
        for (file in files) {
            // The name comes from the file being restored: only ones this app writes are accepted.
            if (!WALLPAPER_NAME.matches(file.name)) continue
            val target = File(wallpaperDir.apply { mkdirs() }, file.name)
            if (target.exists()) continue
            runCatching { target.writeBytes(Base64.decode(file.data, Base64.NO_WRAP)) }
        }
    }

    /** A wallpaper path written by another install of the app points into this one's folder. */
    private fun localPaths(element: JsonElement): JsonObject {
        fun map(value: JsonElement): JsonElement = when (value) {
            is JsonObject -> JsonObject(value.mapValues { map(it.value) })
            is JsonArray -> JsonArray(value.map(::map))
            is JsonPrimitive -> {
                val name = value.content.substringAfterLast('/')
                if (value.isString && value.content.startsWith("/data/") &&
                    value.content.endsWith("/$WALLPAPERS/$name") && WALLPAPER_NAME.matches(name)
                ) {
                    JsonPrimitive(File(wallpaperDir, name).path)
                } else {
                    value
                }
            }
        }
        return map(element) as JsonObject
    }

    // The switch on its own, because flipping it leaves updatedAt alone (see FlowDao.setEnabled).
    private suspend fun fingerprint(all: List<Flow>, variables: List<GlobalVariable>): String {
        val text = all.map { "${it.id}:${it.updatedAt}:${it.enabled}" }.sorted() + variables.map { "${it.name}=${it.defaultValue}" }.sorted()
        return MessageDigest.getInstance("SHA-256").digest(text.joinToString("\n").toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    private fun epoch(instant: String): Long? = runCatching { Instant.parse(instant).toEpochMilli() }.getOrNull()

    private fun StoreInstallEntity.toBackup(secrets: Boolean): BackupStoreInstall {
        val values = if (secrets) setupValues else StoreSecrets.maskOf(setupValues, secretIds).blank(setupValues)
        return BackupStoreInstall(
            slug, installSeq, version, values, secretIds, contentFingerprint, setupTargets,
            installedAt, revokedHandled, revokedReason,
        )
    }

    private fun BackupStoreInstall.toEntity(flowId: String) = StoreInstallEntity(
        flowId = flowId,
        slug = slug,
        installSeq = installSeq,
        version = version,
        setupValues = setupValues,
        secretIds = secretIds,
        contentFingerprint = contentFingerprint,
        setupTargets = setupTargets,
        installedAt = installedAt,
        revokedHandled = revokedHandled,
        revokedReason = revokedReason,
    )

    private companion object {
        const val WALLPAPERS = "wallpapers"
        const val UNKNOWN_CONDITION = "UNKNOWN"

        /** Steps that reach outside or act for the user, beyond what the store counts as risky. */
        val ALSO_SHOWN = setOf(
            ActionType.UI_SET_TEXT, ActionType.UI_SET_CHECKED, ActionType.UI_LONG_PRESS,
        )
        val SPACED_GLOBAL = Regex("^g:\\s+")
        val STEP_FIELD = Regex("""^actions\[(\d+)]""")
        const val MAX_DETAIL_LENGTH = 200

        /** Config keys that name the variable a step writes to. */
        val VARIABLE_TARGET_KEYS = setOf("variable_name", "name", "response_var", "output_variable", "status_variable")
        val WALLPAPER_NAME = Regex("^wp_[0-9a-fA-F-]{36}\\.img$")
    }
}
