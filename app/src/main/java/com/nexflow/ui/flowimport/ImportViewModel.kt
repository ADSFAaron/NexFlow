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
package com.nexflow.ui.flowimport

import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.BuildConfig
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.FlowDocumentTooLarge
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.core.flowschema.VerifiedNexArchive
import com.nexflow.core.flowschema.InvalidFlowDocumentEncoding
import com.nexflow.core.flowschema.ImportItemKind
import com.nexflow.core.flowschema.ImportWarning
import com.nexflow.core.flowschema.ImportWarnings
import com.nexflow.core.flowschema.UnsupportedFlowSchemaVersion
import com.nexflow.core.flowschema.ValidationError
import com.nexflow.core.macrodroid.MdrToFlowConverter
import com.nexflow.core.macrodroid.parser.MdrParser
import com.nexflow.data.FlowAssetStore
import com.nexflow.data.acceptsV2Imports
import com.nexflow.data.toDomain
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

/** A step of a rejected file, numbered from 1 as the editor shows it. */
data class RejectedStep(val number: Int, val actionType: String)

private val STEP_FIELD = Regex("""^actions\[(\d+)]""")

data class RejectedMacro(
    val name: String,
    val conversionIssues: List<ImportWarning>,
    val validationErrors: List<String>,
)

data class ImportResult(
    val imported: Int = 0,
    val warnings: List<ImportWarning> = emptyList(),
    val error: String? = null,
    /** `field: message` for each schema error that made the file unsafe to store; nothing was saved. */
    val rejected: List<String> = emptyList(),
    /** The steps those errors are in — what a user who did not write the file can recognise. */
    val rejectedSteps: List<RejectedStep> = emptyList(),
    val rejectedMacros: List<RejectedMacro> = emptyList(),
    @StringRes val readError: Int? = null,
    val readErrorDetail: String? = null,
) {
    val failed: Boolean get() = error != null || readError != null || rejected.isNotEmpty() ||
        (imported == 0 && rejectedMacros.isNotEmpty())
}

@HiltViewModel
class ImportViewModel internal constructor(
    private val repository: FlowRepository,
    private val globalVariableRepository: GlobalVariableRepository,
    private val formatVersion: Int,
    private val includeV2Drafts: Boolean = false,
    private val assetStore: FlowAssetStore? = null,
) : ViewModel() {
    @Inject constructor(
        repository: FlowRepository,
        globalVariableRepository: GlobalVariableRepository,
        assetStore: FlowAssetStore,
    ) : this(repository, globalVariableRepository, FlowSerializer.CURRENT_SCHEMA_VERSION, acceptsV2Imports, assetStore)

    internal constructor(repository: FlowRepository, globalVariableRepository: GlobalVariableRepository) :
        this(repository, globalVariableRepository, FlowSerializer.CURRENT_SCHEMA_VERSION, acceptsV2Imports)

    private val _result = MutableStateFlow<ImportResult?>(null)
    val result: StateFlow<ImportResult?> = _result.asStateFlow()

    fun importMdr(content: String) {
        viewModelScope.launch {
            val root = MdrParser.parse(content).getOrElse { e ->
                _result.update { ImportResult(error = "Parse failed: ${e.message}") }
                return@launch
            }

            if (root.macros.isEmpty() && root.rejected.isEmpty()) {
                _result.update { ImportResult(error = "No macros found in this MacroDroid file") }
                return@launch
            }

            var imported = 0
            val allWarnings = mutableListOf<ImportWarning>()
            val rejected = root.rejected.mapTo(mutableListOf()) {
                RejectedMacro(it.name, emptyList(), listOf(it.message))
            }

            root.macros.forEach { macro ->
                val conversion = MdrToFlowConverter.convert(macro)
                val flow = conversion.flow
                val conversionIssues = conversion.warnings.filterNot { it.code == ImportWarnings.TAP_SWIPE_GITHUB_ONLY }
                val validationErrors = FlowSchemaValidator.validate(
                    flow, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME, expectedVersion = formatVersion,
                )
                    .filter { it.isError }
                if (conversionIssues.isNotEmpty() || validationErrors.isNotEmpty()) {
                    rejected += RejectedMacro(flow.name, conversionIssues, validationErrors.map { "${it.field}: ${it.message}" })
                    return@forEach
                }

                val id = insertImported(flow.toDomain())
                allWarnings += conversion.warnings.map { it.copy(flowId = id) }
                imported++
            }

            _result.update { ImportResult(imported = imported, warnings = allWarnings, rejectedMacros = rejected) }
        }
    }

    fun importFlowJson(content: String) {
        viewModelScope.launch {
            val flowJson = FlowSerializer.decodeForVersion(content, formatVersion).recoverCatching { error ->
                if (!includeV2Drafts || error !is UnsupportedFlowSchemaVersion || error.actualVersion != 2) throw error
                FlowSerializer.decodeForVersion(content, expectedVersion = 2).getOrThrow()
            }.getOrElse { e ->
                _result.update { ImportResult(error = "Parse failed: ${e.message}") }
                return@launch
            }
            importDecodedFlow(flowJson)
        }
    }

    private suspend fun importDecodedFlow(flowJson: FlowJson, archive: VerifiedNexArchive? = null) {
        if (archive == null && flowJson.assets.orEmpty().isNotEmpty()) {
            readFailure(R.string.flows_import_assets_required)
            return
        }

        fun warning(code: String, vararg args: String, itemKind: ImportItemKind? = null, itemId: String? = null) =
            ImportWarning(code, args.toList(), flowJson.id, flowJson.name, itemKind, itemId)

        val problems = FlowSchemaValidator.validate(
            flowJson, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME,
            expectedVersion = flowJson.schemaVersion,
        ).filter { it.severity != ValidationError.Severity.STRICT }
        val (errors, schemaWarnings) = problems.partition { it.isError }
        // Refuse before touching anything: not even the globals it declares are created.
        if (errors.isNotEmpty()) {
            val steps = errors
                .mapNotNull { STEP_FIELD.find(it.field)?.groupValues?.get(1)?.toIntOrNull() }
                .distinct()
                .mapNotNull { index -> flowJson.actions.getOrNull(index)?.let { RejectedStep(index + 1, it.type) } }
            _result.update { ImportResult(rejected = errors.map { "${it.field}: ${it.message}" }, rejectedSteps = steps) }
            return
        }

        val domain = try {
            flowJson.toDomain()
        } catch (error: IllegalArgumentException) {
            _result.update { ImportResult(rejected = listOf(error.message ?: "Unsupported flow data")) }
            return
        }
        val warnings = schemaWarnings
            .map { warning(ImportWarnings.SCHEMA_ERROR, it.field, it.message) }
            .toMutableList()
        flowJson.actions.filter { it.origin?.bindingStatus == BindingStatus.NEEDS_BINDING }.forEach { action ->
            warnings += warning(
                ImportWarnings.NEEDS_BINDING, action.type, action.origin?.description.orEmpty(),
                itemKind = ImportItemKind.ACTION, itemId = action.id,
            )
        }
        val persist: suspend () -> String = {
            warnings += reconcileGlobals(flowJson).map { (code, name) -> warning(code, name) }
            insertImported(domain)
        }
        val id = if (archive == null) persist() else checkNotNull(assetStore).importPack(archive, persist)
        _result.update { ImportResult(imported = 1, warnings = warnings.map { it.copy(flowId = id) }) }
    }

    /** A concurrent import or an unreadable stored row can also own the requested id. */
    private suspend fun insertImported(imported: Flow): String {
        var flow = imported
        while (!repository.insertIfAbsent(flow)) {
            flow = flow.copy(id = UUID.randomUUID().toString())
        }
        return flow.id
    }

    /**
     * Creates the globals an imported flow declares but this device doesn't have yet, and reports
     * any `g:` name the flow uses without declaring — those would otherwise fail at run time.
     * An existing global is never overwritten: another flow may already be using its value.
     */
    private suspend fun reconcileGlobals(flowJson: FlowJson): List<Pair<String, String>> {
        val warnings = mutableListOf<Pair<String, String>>()
        val existing = globalVariableRepository.currentValues().keys.toMutableSet()

        flowJson.globalVariables.forEach { g ->
            if (g.name in existing) return@forEach
            globalVariableRepository.save(
                GlobalVariable(
                    name = g.name,
                    type = VariableType.valueOf(g.type),
                    defaultValue = g.defaultValue,
                    // Live values are device state and don't travel: start at the default.
                    currentValue = g.defaultValue,
                ),
            )
            existing += g.name
            warnings += ImportWarnings.GLOBAL_CREATED to "${FlowInterpreter.GLOBAL_PREFIX}${g.name}"
        }

        val undeclared = referencedGlobalNames(flowJson) - existing
        undeclared.sorted().forEach {
            warnings += ImportWarnings.GLOBAL_UNDECLARED to "${FlowInterpreter.GLOBAL_PREFIX}$it"
        }
        return warnings
    }

    /** Every `{{g:x}}` reference and `g:x` SET_VARIABLE target in the file, un-prefixed. */
    private fun referencedGlobalNames(flowJson: FlowJson): Set<String> {
        val text = (flowJson.actions.map { it.config.toString() } + flowJson.triggers.map { it.config.toString() })
            .joinToString("\n")
        val names = GLOBAL_REF_REGEX.findAll(text).map { it.groupValues[1].trim() }.toMutableSet()
        flowJson.actions.filter { it.type == "SET_VARIABLE" }.forEach { a ->
            val target = (a.config["variable_name"] ?: a.config["name"])
                ?.toString()?.trim('"')?.trim().orEmpty()
            if (target.startsWith(FlowInterpreter.GLOBAL_PREFIX)) {
                names += target.removePrefix(FlowInterpreter.GLOBAL_PREFIX)
            }
        }
        return names
    }

    fun importDocument(resolver: ContentResolver, uri: Uri) {
        viewModelScope.launch {
            val content = try {
                withContext(Dispatchers.IO) {
                    require(uri.scheme == ContentResolver.SCHEME_CONTENT)
                    val stream = resolver.openInputStream(uri) ?: throw IOException("No stream")
                    stream.buffered().use { input ->
                        if (input.isZip()) {
                            importArchive(input)
                            null
                        } else {
                            FlowSerializer.readDocument(input)
                        }
                    }
                }
            } catch (_: FlowDocumentTooLarge) {
                readFailure(R.string.flows_import_file_too_large)
                return@launch
            } catch (_: InvalidFlowDocumentEncoding) {
                readFailure(R.string.flows_import_file_encoding)
                return@launch
            } catch (_: IOException) {
                readFailure(R.string.flows_import_file_unreadable)
                return@launch
            } catch (_: SecurityException) {
                readFailure(R.string.flows_import_file_unreadable)
                return@launch
            } catch (_: IllegalArgumentException) {
                readFailure(R.string.flows_import_file_unreadable)
                return@launch
            }
            if (content != null) importAuto(content)
        }
    }

    private fun BufferedInputStream.isZip(): Boolean {
        mark(4)
        val zip = read() == 0x50 && read() == 0x4b
        reset()
        return zip
    }

    private suspend fun importArchive(input: BufferedInputStream) {
        val store = assetStore
        if (store == null || !(includeV2Drafts || formatVersion == 2)) {
            readFailure(R.string.flows_import_pack_unavailable)
            return
        }
        try {
            store.open(input).use { archive ->
                if (archive.manifest.kind == NexArchiveKind.FLOW_PACK) {
                    importDecodedFlow(checkNotNull(archive.flow), archive)
                } else {
                    readFailure(R.string.flows_import_pack_required)
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            _result.value = ImportResult(readError = R.string.flows_import_pack_invalid,
                readErrorDetail = error.message.orEmpty().take(400))
        }
    }

    private fun readFailure(@StringRes reason: Int) {
        _result.value = ImportResult(readError = reason)
    }

    /**
     * Picks the reader by what the file actually is. A MacroDroid export is JSON too, so the
     * shape of the content decides — testing for a leading brace would send every .mdr to the
     * .flow reader, where it can only fail.
     */
    fun importAuto(content: String) {
        viewModelScope.launch {
            val macroDroid = try {
                withContext(Dispatchers.Default) {
                    FlowSerializer.checkDocumentBounds(content)
                    MdrParser.looksLikeMacroDroid(content)
                }
            } catch (_: FlowDocumentTooLarge) {
                readFailure(R.string.flows_import_file_too_large)
                return@launch
            } catch (error: IllegalArgumentException) {
                _result.value = ImportResult(error = error.message)
                return@launch
            }
            if (macroDroid) importMdr(content) else importFlowJson(content)
        }
    }

    internal suspend fun refreshReview() {
        val review = _result.value ?: return
        val flowIds = review.warnings.filter { it.code == ImportWarnings.NEEDS_BINDING }.mapNotNull { it.flowId }.toSet()
        if (flowIds.isEmpty()) return
        val saved = flowIds.associateWith { repository.getById(it) }
        val remaining = review.warnings.filter { warning ->
            if (warning.code != ImportWarnings.NEEDS_BINDING || warning.itemId == null) return@filter true
            val flow = saved[warning.flowId] ?: return@filter true
            flow.actions.any { it.id == warning.itemId && it.origin?.bindingStatus == BindingStatus.NEEDS_BINDING }
        }
        _result.compareAndSet(review, review.copy(warnings = remaining))
    }

    fun clearResult() = _result.update { null }

    private companion object {
        // Both braces escaped explicitly — an unescaped `}}` trips some Android regex engines.
        val GLOBAL_REF_REGEX = Regex("""\{\{${FlowInterpreter.GLOBAL_PREFIX}([^}]+)\}\}""")
    }
}
