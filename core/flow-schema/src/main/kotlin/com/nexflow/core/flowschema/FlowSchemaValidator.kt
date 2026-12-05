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
package com.nexflow.core.flowschema

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

private val UUID_REGEX = Regex(
    "^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$",
    RegexOption.IGNORE_CASE,
)
private val VARIABLE_NAME_REGEX = Regex("^[a-zA-Z_][a-zA-Z0-9_]*$")
private val VARIABLE_TYPES = setOf("STRING", "INTEGER", "BOOLEAN", "DECIMAL")
private const val MAX_ACTIONS_NESTING = 20
private const val MAX_PROMPT_LENGTH = 100
private val retiredGestureActions = setOf("SIMULATE_TAP", "SIMULATE_SWIPE")

object FlowSchemaValidator {
    /**
     * Every problem with [flow]. An [ValidationError.Severity.ERROR] means the file cannot be
     * stored safely or run as written; a [ValidationError.Severity.WARNING] is something NexFlow's
     * own editor lets a user create (an empty section, a long name, a variable called "my var"),
     * so a flow exported from this app always imports back. A [ValidationError.Severity.STRICT]
     * is harmless on a device and only matters to the flow store, which wants uniform files.
     */
    fun validate(
        flow: FlowJson,
        catalog: FlowCatalog = FlowCatalog.bundled,
        flavor: String? = null,
        appVersion: String? = null,
        expectedVersion: Int = FlowSerializer.CURRENT_SCHEMA_VERSION,
    ): List<ValidationError> {
        if (flow.schemaVersion != expectedVersion || expectedVersion !in 1..2) {
            return listOf(ValidationError("schema_version", "Unsupported version: ${flow.schemaVersion}"))
        }
        return validateContract(flow, catalog, flavor, appVersion)
    }

    /** Same contract checks for a decoded file and for the format fixtures. */
    internal fun validateContract(
        flow: FlowJson,
        catalog: FlowCatalog = FlowCatalog.bundled,
        flavor: String? = null,
        appVersion: String? = null,
    ): List<ValidationError> {
        val isV2 = flow.schemaVersion == 2
        val contract = inspectFlowExecution(flow)
        val errors = contract.errors.toMutableList()
        val requirements = catalog.requirementsFor(flow, contract.capabilities)
        if (isV2) {
            flow.requirements?.let { declared ->
                if (declared.minAppVersion != requirements.minAppVersion) {
                    errors += ValidationError("requirements.min_app_version", "Expected ${requirements.minAppVersion}")
                }
                if (!requirements.flavors.containsAll(declared.flavors)) {
                    errors += ValidationError("requirements.flavors", "Supported builds: ${requirements.flavors.joinToString()}")
                }
                if (declared.capabilities.toSet() != requirements.capabilities.toSet()) {
                    errors += ValidationError("requirements.capabilities", "Expected ${requirements.capabilities.joinToString()}")
                }
                if (flavor != null && flavor !in declared.flavors) {
                    errors += ValidationError("requirements.flavors", "Unavailable in this build")
                }
            }
        }
        val minimum = requirements.minAppVersion
        if (appVersion != null && appVersionOrder.compare(appVersion, minimum) < 0) {
            errors += ValidationError("requirements.min_app_version", "Requires NexFlow $minimum or later")
        }
        if (!UUID_REGEX.matches(flow.id)) {
            // MacroDroid imports keep the macro's numeric guid; import picks a fresh id on a clash anyway.
            errors += strict("id", "Not a valid UUID v4: ${flow.id}")
        }
        if (flow.name.isBlank()) errors += ValidationError("name", "Must not be blank")
        if (flow.name.length > 100) errors += warning("name", "Exceeds 100 characters")
        if (flow.description.length > 2000) errors += warning("description", "Exceeds 2000 characters")
        if (flow.triggers.isEmpty()) errors += warning("triggers", "Must contain at least one trigger")
        if (flow.actions.isEmpty()) errors += warning("actions", "Must contain at least one action")
        if (flow.triggerLogic !in listOf("ANY", "ALL")) {
            errors += ValidationError("trigger_logic", "Must be ANY or ALL")
        }

        fun validateStep(kind: String, index: Int, type: String, config: JsonObject, entry: FlowCatalog.StepEntry?) {
            val path = "${kind}s[$index]"
            if (entry == null) {
                errors += ValidationError("$path.type", "Unknown $kind: $type")
                return
            }
            if (flavor != null && flavor !in entry.flavors) {
                errors += ValidationError("$path.type", "Unavailable in this build: $type")
            }
            errors += entry.validateConfig(type, config, path, allowBlank = true, strictTypes = isV2)
        }

        flow.triggers.forEachIndexed { i, t ->
            validateStep("trigger", i, t.type, t.config, catalog.triggers[t.type])
            // Item ids live inside their flow's row, so any unique string works; MacroDroid's are numbers.
            if (!UUID_REGEX.matches(t.id)) errors += strict("triggers[$i].id", "Invalid UUID")
        }

        flow.conditions.forEachIndexed { i, condition ->
            val type = if (isV2) condition.type else condition.type.trim().uppercase()
            validateStep("condition", i, condition.type, condition.config, catalog.conditions[type])
        }

        flow.actions.forEachIndexed { i, a ->
            when {
                isV2 && V2Actions.contains(a.type) -> Unit // Checked by the structured action contract.
                isV2 && a.type in retiredGestureActions ->
                    errors += ValidationError("actions[$i].type", "Unsupported action: ${a.type}")
                else -> validateStep("action", i, a.type, a.config, catalog.actions[a.type])
            }
            if (!UUID_REGEX.matches(a.id)) errors += strict("actions[$i].id", "Invalid UUID")
            if (a.order < 0) errors += ValidationError("actions[$i].order", "Must be ≥ 0")
        }

        errors += validateControlFlow(flow.actions)

        flow.variables.forEachIndexed { i, v ->
            if (!VARIABLE_NAME_REGEX.matches(v.name)) {
                errors += warning("variables[$i].name", "Invalid identifier: ${v.name}")
            }
            if (v.type !in VARIABLE_TYPES) {
                errors += ValidationError("variables[$i].type", "Unknown type: ${v.type}")
            } else if (isV2 && !validDefault(v.type, v.defaultValue)) {
                errors += ValidationError("variables[$i].default_value", "Expected ${v.type}")
            }
            if ((v.prompt?.length ?: 0) > MAX_PROMPT_LENGTH) {
                errors += ValidationError("variables[$i].prompt", "At most $MAX_PROMPT_LENGTH characters")
            }
        }

        flow.globalVariables.forEachIndexed { i, variable ->
            if (variable.type !in VARIABLE_TYPES) {
                errors += ValidationError("global_variables[$i].type", "Unknown type: ${variable.type}")
            }
        }
        return errors
    }

    private fun validDefault(type: String, value: JsonElement): Boolean {
        val primitive = value as? JsonPrimitive ?: return false
        if (type == "STRING") return primitive.isString
        if (primitive.isString) return false
        return when (type) {
            "INTEGER" -> primitive.longOrNull != null
            "DECIMAL" -> primitive.content.toBigDecimalOrNull() != null
            "BOOLEAN" -> primitive.booleanOrNull != null
            else -> false
        }
    }

    private fun validateControlFlow(actions: List<ActionJson>): List<ValidationError> {
        val errors = mutableListOf<ValidationError>()
        val stack = ArrayDeque<String>()
        for ((index, action) in actions.withIndex().sortedBy { it.value.order }) {
            val field = "actions[$index].type"
            val type = action.type
            when (type) {
                "IF_BLOCK", "REPEAT_BLOCK", "SHOW_MENU" -> {
                    if (stack.size >= MAX_ACTIONS_NESTING) {
                        errors += ValidationError(field, "Control-flow nesting exceeds $MAX_ACTIONS_NESTING")
                        return errors
                    }
                    stack.addLast(type)
                }
                "ELSE_BLOCK" -> {
                    if (stack.lastOrNull() == "IF_BLOCK") {
                        stack.removeLast()
                        stack.addLast(type)
                    } else {
                        errors += ValidationError(field, "ELSE_BLOCK requires an IF_BLOCK without an ELSE")
                    }
                }
                "MENU_CASE" -> if (stack.lastOrNull() != "SHOW_MENU") {
                    errors += ValidationError(field, "MENU_CASE requires an enclosing SHOW_MENU")
                }
                "END_IF", "END_REPEAT", "END_MENU" -> {
                    val matches = when (type) {
                        "END_IF" -> stack.lastOrNull() in setOf("IF_BLOCK", "ELSE_BLOCK")
                        "END_REPEAT" -> stack.lastOrNull() == "REPEAT_BLOCK"
                        else -> stack.lastOrNull() == "SHOW_MENU"
                    }
                    if (matches) stack.removeLast()
                    else errors += ValidationError(field, "Unexpected $type inside ${stack.lastOrNull() ?: "top level"}")
                }
            }
        }
        if (stack.isNotEmpty()) errors += ValidationError("actions", "Unclosed control flow: ${stack.joinToString()}")
        return errors
    }
}

private fun warning(field: String, message: String) =
    ValidationError(field, message, ValidationError.Severity.WARNING)

private fun strict(field: String, message: String) =
    ValidationError(field, message, ValidationError.Severity.STRICT)

data class ValidationError(
    val field: String,
    val message: String,
    val severity: Severity = Severity.ERROR,
) {
    enum class Severity {
        /** Cannot be stored or run as written. */
        ERROR,

        /** Worth telling the user; NexFlow itself can produce it. */
        WARNING,

        /** Harmless on a device; only the flow store rejects it. */
        STRICT,
    }

    val isError: Boolean get() = severity == Severity.ERROR
}
