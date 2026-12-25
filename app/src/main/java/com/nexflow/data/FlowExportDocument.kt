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

import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.GlobalVariableJson
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.data.store.SecretMask
import kotlinx.serialization.json.JsonPrimitive

/**
 * A flow as it leaves the device: the `.flow` export, and the starting point of a store
 * submission. What is the user's own stays behind (asked-for answers, store secrets, the live
 * values of global variables); what the flow needs to run elsewhere (the declarations of the
 * globals it uses) goes with it.
 */
object FlowExportDocument {

    /** @param keepAnswers only for a password-protected backup, which goes to no one else. */
    fun of(
        flow: Flow,
        globals: List<GlobalVariable>,
        mask: SecretMask = SecretMask.NONE,
        keepAnswers: Boolean = false,
    ): FlowJson =
        flow.toFlowJson().let { json ->
            // An asked-for value is the user's own answer (a plate, a name): the recipient gets the
            // question, not this device's answer.
            json.copy(variables = json.variables.map { v ->
                if (!keepAnswers && v.askOnRun && v.type == "STRING") v.copy(defaultValue = JsonPrimitive("")) else v
            })
        }.copy(
            // Declare the globals this flow uses so it still runs after import elsewhere;
            // only the declaration travels, never this device's live value.
            globalVariables = referencedGlobals(flow, globals).map { g ->
                GlobalVariableJson(g.name, g.type.name, g.defaultValue)
            },
        ).withDerivedRequirements().let { mask.blank(it) }

    /**
     * What a file says it needs is worked out from its steps here rather than copied from the
     * database: an import refuses a file whose list does not match, and not every edit updates it.
     * A narrower set of builds that the flow declared is kept.
     */
    private fun FlowJson.withDerivedRequirements(): FlowJson {
        val derived = FlowCatalog.bundled.requirementsFor(this)
        val declared = requirements?.flavors.orEmpty().filter { it in derived.flavors }
        return copy(requirements = derived.copy(flavors = declared.ifEmpty { derived.flavors }))
    }

    /** Globals named by a `{{g:x}}` reference or a `g:x` SET_VARIABLE target anywhere in [f]. */
    private fun referencedGlobals(f: Flow, globals: List<GlobalVariable>): List<GlobalVariable> {
        val text = (f.actions.flatMap { it.config.values } + f.triggers.flatMap { it.config.values } +
            f.conditions.flatMap { it.config.values }).joinToString("\n")
        val referenced = GLOBAL_REF_REGEX.findAll(text).map { it.groupValues[1].trim() }.toMutableSet()
        f.actions.flatMap {
            when (it.type) {
                ActionType.SET_VARIABLE -> listOfNotNull(it.config["variable_name"] ?: it.config["name"])
                ActionType.TEXT_TRANSFORM -> listOfNotNull(it.config["output_variable"])
                ActionType.UI_QUERY -> listOfNotNull(it.config["output_variable"], it.config["status_variable"])
                else -> emptyList()
            }
        }
            .filter { it.startsWith(FlowInterpreter.GLOBAL_PREFIX) }
            .forEach { referenced += it.removePrefix(FlowInterpreter.GLOBAL_PREFIX) }
        return globals.filter { it.name in referenced }
    }

    // Both braces are escaped explicitly — an unescaped `}}` trips some Android regex engines.
    private val GLOBAL_REF_REGEX = Regex("""\{\{${FlowInterpreter.GLOBAL_PREFIX}([^}]+)\}\}""")
}
