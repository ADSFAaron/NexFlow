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
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.ValidationError
import com.nexflow.core.flowschema.typedConfig
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import com.nexflow.data.toDomain
import com.nexflow.data.toFlowJson
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Why a store flow could not be installed. */
sealed interface StoreInstallError {
    /** These setup fields (by id) are still empty. */
    data class MissingSetup(val ids: List<String>) : StoreInstallError

    /** A setup value tried to use a `{{variable}}`; setup fields take literal values only. */
    data class VariableInSetup(val ids: List<String>) : StoreInstallError

    /** The flow, with the setup values in it, does not pass this build's checks. */
    data class Invalid(val problems: List<String>) : StoreInstallError
}

/**
 * Turns a store bundle plus the user's setup answers into a flow on this phone
 * (docs/flow-store/DESIGN.md, P3 "安裝"):
 *
 * 1. setup values are written into the config as literal text, never as variables, because
 *    `ActionPolicy.LITERAL_ONLY_KEYS` refuse variables at run time. A text on screen goes to every
 *    place the flow has its placeholder;
 * 2. every global the flow declares is renamed `store_<slug>[_<n>]__<name>`, and every use of it
 *    rewritten, so two store flows (or two copies of one) never share state by accident;
 * 3. the result is checked by the same validator an import uses;
 * 4. it is saved switched off, with a fresh id, and an install record saying where it came from.
 */
@Singleton
class StoreInstaller @Inject constructor(
    private val flows: FlowRepository,
    private val globals: GlobalVariableRepository,
    private val installs: StoreInstallDao,
) {
    sealed interface Result {
        data class Installed(val flowId: String) : Result
        data class Refused(val error: StoreInstallError) : Result
    }

    /**
     * @param text the store's title and description in the user's language; the new flow takes them
     * as its name and description, so it reads in the language the store page did. Null keeps the
     * author's own.
     */
    suspend fun install(
        meta: StoreMeta,
        flow: FlowJson,
        setupValues: Map<String, String>,
        text: StoreMeta.Text? = null,
    ): Result {
        val existingGlobals = globals.currentValues().keys
        val seq = nextInstallSeq(meta.slug, installs.maxInstallSeq(meta.slug), existingGlobals)
        val prepared = when (val p = prepare(meta, flow, setupValues, seq, UUID.randomUUID().toString(), text)) {
            is Prepared.Ready -> p
            is Prepared.Refused -> return Result.Refused(p.error)
        }
        val problems = FlowSchemaValidator.validate(
            prepared.flow, flavor = BuildConfig.FLAVOR, appVersion = BuildConfig.VERSION_NAME,
        ).filter { it.severity == ValidationError.Severity.ERROR }
        if (problems.isNotEmpty()) {
            return Result.Refused(StoreInstallError.Invalid(problems.map { "${it.field}: ${it.message}" }))
        }

        var domain = prepared.flow.toDomain(forceDisabled = true)
        while (!flows.insertIfAbsent(domain)) domain = domain.copy(id = UUID.randomUUID().toString())
        prepared.flow.globalVariables.filter { it.name !in existingGlobals }.forEach { g ->
            globals.save(
                GlobalVariable(
                    name = g.name,
                    type = VariableType.entries.find { it.name == g.type } ?: VariableType.STRING,
                    defaultValue = g.defaultValue,
                    currentValue = g.defaultValue,
                ),
            )
        }
        val targets = targetsIn(meta, flow)
        installs.upsert(
            StoreInstallEntity(
                flowId = domain.id,
                slug = meta.slug,
                installSeq = seq,
                version = meta.version,
                setupValues = StoreJson.json.encodeToString(SETUP_VALUES, setupValues.filterKeys { id -> meta.setup.any { it.id == id } }),
                secretIds = StoreJson.json.encodeToString(SECRET_IDS, meta.setup.filter { it.secret }.map { it.id }),
                // The same path an update later takes on the stored flow, so the two compare equal.
                contentFingerprint = fingerprintOf(domain.toFlowJson(), targets),
                setupTargets = StoreJson.json.encodeToString(TARGETS, targets),
                installedAt = System.currentTimeMillis(),
            ),
        )
        return Result.Installed(domain.id)
    }

    sealed interface Prepared {
        data class Ready(val flow: FlowJson) : Prepared
        data class Refused(val error: StoreInstallError) : Prepared
    }

    companion object {
        private val SETUP_VALUES = MapSerializer(String.serializer(), String.serializer())
        val SECRET_IDS = ListSerializer(String.serializer())
        val TARGETS = ListSerializer(SetupField.Target.serializer())

        /** Keys whose whole value names a variable to write, as SET_VARIABLE and HTTP_REQUEST store it. */
        private val VARIABLE_TARGET_KEYS = setOf("variable_name", "name", "response_var", "output_variable")

        /** The `g:` prefix a copy's globals get. The first copy has no number. */
        fun globalPrefix(slug: String, seq: Int): String =
            "store_" + slug.replace('-', '_') + if (seq > 1) "_$seq" else ""

        /**
         * The copy number for a new install of [slug]: above every copy still installed, and past
         * any prefix that is still taken by a global. A deleted copy may have left its globals
         * behind, and another slug can produce the same prefix (`a` copy 2 and `a-2` copy 1).
         */
        fun nextInstallSeq(slug: String, maxInstalled: Int, existingGlobals: Set<String>): Int {
            var seq = maxInstalled + 1
            while (existingGlobals.any { it.startsWith(globalPrefix(slug, seq) + "__") }) seq++
            return seq
        }

        /** Applies setup values and renames globals; does not touch the database. */
        fun prepare(
            meta: StoreMeta,
            flow: FlowJson,
            setupValues: Map<String, String>,
            seq: Int,
            newId: String,
            text: StoreMeta.Text? = null,
        ): Prepared {
            val missing = meta.setup.filter { it.required && setupValues[it.id].isNullOrBlank() }.map { it.id }
            if (missing.isNotEmpty()) return Prepared.Refused(StoreInstallError.MissingSetup(missing))
            val withVariables = meta.setup.filter { "{{" in setupValues[it.id].orEmpty() }.map { it.id }
            if (withVariables.isNotEmpty()) return Prepared.Refused(StoreInstallError.VariableInSetup(withVariables))

            val prefix = globalPrefix(meta.slug, seq)
            val renames = flow.globalVariables.associate { it.name to "${prefix}__${it.name}" }
            // An optional field left blank is not written at all: the flow keeps the author's value.
            val values = meta.setup
                .filter { !setupValues[it.id].isNullOrBlank() }
                .associate { Triple(it.target.kind, it.target.item, it.target.key) to setupValues.getValue(it.id).trim() }

            // An answer is typed by the user as text; the field may be a number or a switch.
            fun config(kind: String, id: String, config: JsonObject, definition: FlowCatalog.StepEntry?) = JsonObject(
                config.mapValues { (key, value) ->
                    values[Triple(kind, id, key)]
                        ?.let { typedConfig(JsonObject(mapOf(key to JsonPrimitive(it))), definition).getValue(key) }
                        ?: renameGlobals(key, value, renames)
                },
            )
            val catalog = FlowCatalog.bundled
            val filled = ScreenTexts.fill(
                flow,
                meta.setup.filter { it.target.kind == SetupField.Target.SCREEN_TEXT }
                    .associate { it.target.key to setupValues.getValue(it.id).trim() },
            )
            // The store never publishes one nobody is asked for; left in, a step would look for the placeholder.
            val unasked = ScreenTexts.uses(filled).mapNotNull { ScreenTexts.placeholderId(it.value) }.distinct()
            if (unasked.isNotEmpty()) return Prepared.Refused(StoreInstallError.MissingSetup(unasked))

            return Prepared.Ready(
                flow.copy(
                    id = newId,
                    name = text?.title?.takeIf { it.isNotBlank() } ?: flow.name,
                    description = text?.description?.takeIf { it.isNotBlank() } ?: flow.description,
                    enabled = false,
                    triggers = flow.triggers.map {
                        it.copy(config = config("trigger", it.id, it.config, catalog.triggers[it.type]))
                    },
                    conditions = flow.conditions.map {
                        it.copy(config = config("condition", it.id, it.config, catalog.conditions[it.type]))
                    },
                    actions = filled.actions.map {
                        it.copy(config = config("action", it.id, it.config, catalog.actions[it.type]))
                    },
                    globalVariables = flow.globalVariables.map { it.copy(name = renames.getValue(it.name)) },
                ),
            )
        }

        private fun renameGlobals(key: String, value: JsonElement, renames: Map<String, String>): JsonElement {
            if (renames.isEmpty()) return value
            return when (value) {
                is JsonObject -> JsonObject(value.mapValues { (k, v) -> renameGlobals(k, v, renames) })
                is JsonArray -> JsonArray(value.map { renameGlobals(key, it, renames) })
                is JsonPrimitive -> {
                    val text = value.contentOrNull
                    if (!value.isString || text == null) return value
                    val prefix = FlowInterpreter.GLOBAL_PREFIX
                    val trimmed = text.trim()
                    if (key in VARIABLE_TARGET_KEYS && trimmed.startsWith(prefix)) {
                        renames[trimmed.removePrefix(prefix)]?.let { return JsonPrimitive(prefix + it) }
                    }
                    JsonPrimitive(
                        REFERENCE.replace(text) { m ->
                            val name = m.groupValues[1].trim()
                            if (name.startsWith(prefix)) {
                                renames[name.removePrefix(prefix)]?.let { "{{$prefix$it}}" } ?: m.value
                            } else m.value
                        },
                    )
                }
            }
        }

        /** Same pattern the interpreter resolves references with. */
        private val REFERENCE = Regex("""\{\{([^{}]+)\}\}""")

        /**
         * Where the answers to [meta]'s setup end up in [flow], which is as the store ships it: a
         * text on screen is one answer for as many places as have its placeholder.
         */
        fun targetsIn(meta: StoreMeta, flow: FlowJson): List<SetupField.Target> =
            meta.setup.flatMap { placesOf(it, flow) }

        fun placesOf(field: SetupField, flow: FlowJson): List<SetupField.Target> =
            if (field.target.kind != SetupField.Target.SCREEN_TEXT) {
                listOf(field.target)
            } else {
                ScreenTexts.uses(flow).filter { ScreenTexts.placeholderId(it.value) == field.target.key }
                    .map { SetupField.Target(SetupField.Target.ACTION_PATH, it.action, it.pointer) }
            }

        /** What [flow] holds at [target] now. Null when the place is gone or holds more than a text. */
        fun valueAt(flow: FlowJson, target: SetupField.Target): String? {
            val config = when (target.kind) {
                SetupField.Target.ACTION_PATH ->
                    return ScreenTexts.uses(flow).find { it.action == target.item && it.pointer == target.key }?.value
                "trigger" -> flow.triggers.find { it.id == target.item }?.config
                "condition" -> flow.conditions.find { it.id == target.item }?.config
                else -> flow.actions.find { it.id == target.item }?.config
            }
            return (config?.get(target.key) as? JsonPrimitive)?.contentOrNull
        }

        /**
         * A hash of what the store shipped, independent of what the user typed into setup and of
         * device state (id, on/off, timestamps). Comparing it later says whether the user changed
         * the flow itself, which decides whether an update may replace it (P4).
         */
        fun fingerprint(flow: FlowJson, setup: List<SetupField>): String = fingerprintOf(flow, setup.map { it.target })

        /** [fingerprint] for targets remembered from an earlier install, whose meta is no longer around. */
        fun fingerprintOf(flow: FlowJson, targets: List<SetupField.Target>): String {
            val normalized = blankSetup(flow, targets).copy(
                id = "", enabled = false, createdAt = "", updatedAt = "",
                // Which globals a flow declares is an export concern; the stored flow does not carry them.
                globalVariables = emptyList(),
            )
            return sha256Hex(StoreJson.json.encodeToString(FlowJson.serializer(), normalized).toByteArray())
        }

        /** [flow] with every config field a setup target owns emptied, so setup answers do not count as changes. */
        fun blankSetup(flow: FlowJson, targets: List<SetupField.Target>): FlowJson {
            val blank = targets.map { Triple(it.kind, it.item, it.key) }.toSet()
            fun config(kind: String, id: String, config: JsonObject) =
                JsonObject(config.mapValues { (key, value) -> if (Triple(kind, id, key) in blank) JsonPrimitive("") else value })
            val texts = targets.filter { it.kind == SetupField.Target.ACTION_PATH }.map { it.item to it.key }.toSet()
            return flow.copy(
                triggers = flow.triggers.map { it.copy(config = config("trigger", it.id, it.config)) },
                conditions = flow.conditions.map { it.copy(config = config("condition", it.id, it.config)) },
                actions = ScreenTexts.blank(flow, texts).actions.map { it.copy(config = config("action", it.id, it.config)) },
            )
        }
    }
}
