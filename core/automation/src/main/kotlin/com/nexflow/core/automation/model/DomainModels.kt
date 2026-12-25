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
package com.nexflow.core.automation.model

import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.encodeTextConfig
import com.nexflow.core.flowschema.fieldText
import com.nexflow.core.flowschema.isGuardedUiStep
import kotlinx.serialization.json.JsonObject

enum class VariableType { STRING, INTEGER, BOOLEAN, DECIMAL }

enum class ExecutionStatus { SUCCESS, FAIL, SKIPPED }

enum class TriggerLogic { ANY, ALL }

data class Flow(
    val id: String,
    val schemaVersion: Int,
    val name: String,
    val description: String,
    val author: String?,
    /** Key into the built-in icon catalog (see app FlowIcons); null = default icon. */
    val icon: String? = null,
    /** Background color as ARGB hex, e.g. "#FF6750A4"; null = theme default. */
    val iconColor: String? = null,
    val tags: List<String>,
    val enabled: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
    val triggers: List<Trigger>,
    val triggerLogic: TriggerLogic,
    val conditions: List<Condition>,
    val actions: List<Action>,
    val variables: List<Variable>,
    val metadata: FlowMetadata? = null,
)

/** The persisted configuration is JSON. Scalar executors and text fields read a view of it. */
interface ConfiguredStep {
    val configJson: JsonObject
    val config: Map<String, String> get() = ConfigText(configJson, definition())
}

private fun ConfiguredStep.definition(): FlowCatalog.StepEntry? = when (this) {
    is Action -> FlowCatalog.bundled.actions[type.name]
    is Trigger -> FlowCatalog.bundled.triggers[type.name]
    is Condition -> FlowCatalog.bundled.conditions[type.trim().uppercase()]
    else -> null
}

private class ConfigText(
    private val json: JsonObject,
    private val definition: FlowCatalog.StepEntry?,
) : AbstractMap<String, String>() {
    override val size: Int get() = json.size
    override fun containsKey(key: String): Boolean = json.containsKey(key)
    override fun get(key: String): String? = json[key]?.fieldText(definition?.keys?.get(key))
    override val entries: Set<Map.Entry<String, String>>
        get() = json.mapValues { (key, value) -> value.fieldText(definition?.keys?.get(key)) }.entries
}

data class Trigger(
    val id: String,
    val type: TriggerType,
    override val configJson: JsonObject,
) : ConfiguredStep {
    constructor(id: String, type: TriggerType, config: Map<String, String>) :
        this(id, type, encodeTextConfig(config, FlowCatalog.bundled.triggers[type.name]))

    fun withTextFields(fields: Map<String, String>) = copy(configJson = encodeTextConfig(fields, definition(), configJson))
}

data class Action(
    val id: String,
    val type: ActionType,
    override val configJson: JsonObject,
    val order: Int,
    val enabled: Boolean,
    val policy: ActionPolicy? = null,
    val origin: ActionOrigin? = null,
) : ConfiguredStep {
    constructor(id: String, type: ActionType, config: Map<String, String>, order: Int, enabled: Boolean) :
        this(id, type, encodeTextConfig(config, FlowCatalog.bundled.actions[type.name]), order, enabled)

    fun withTextFields(fields: Map<String, String>) = copy(configJson = encodeTextConfig(fields, definition(), configJson))
}

data class Condition(
    val id: String,
    val type: String,
    override val configJson: JsonObject,
    val negate: Boolean,
) : ConfiguredStep {
    constructor(id: String, type: String, config: Map<String, String>, negate: Boolean) :
        this(id, type, encodeTextConfig(config, FlowCatalog.bundled.conditions[type.trim().uppercase()]), negate)

    fun withTextFields(fields: Map<String, String>, negate: Boolean) =
        copy(configJson = encodeTextConfig(fields, definition(), configJson), negate = negate)
}

/**
 * Whether any step looks for something on screen; see [isGuardedUiStep]. Flows without such a step
 * run the plain way: no queue for the screen, no run time limit, no journal and no pause control.
 */
val Flow.hasGuardedUiSteps: Boolean
    get() = actions.any { isGuardedUiStep(it.type.name, it.configJson) }

data class Variable(
    val name: String,
    val type: VariableType,
    val defaultValue: String,
    /** Ask for the value when the user runs the flow by hand; [defaultValue] pre-fills the answer. */
    val askOnRun: Boolean = false,
    /** The question to show; the variable's name when null. */
    val prompt: String? = null,
)

/**
 * A global (cross-flow) variable, referenced in any flow as `{{g:name}}`.
 * Unlike [Variable] it is not owned by a flow and its [currentValue] persists between runs,
 * so one flow can write it and another can read the updated value.
 */
data class GlobalVariable(
    val name: String,
    val type: VariableType,
    val defaultValue: String,
    val currentValue: String,
)

data class ExecutionLog(
    val id: String,
    val flowId: String,
    val triggeredAt: Long,
    val status: ExecutionStatus,
    val errorMessage: String?,
    val executionDurationMs: Long,
)

/**
 * One action's outcome within a single run — the rows behind the per-run build log.
 *
 * A run's [ExecutionLog] says only whether the flow as a whole worked; that leaves "it failed"
 * with no way to tell *which* of twenty actions failed, and a successful run with nothing to show
 * at all. These steps are that missing detail.
 *
 * Steps are stored flat, in execution order ([seq]), with the nesting recovered from [depth] —
 * a tree would have to be rebuilt against the flow's current action list, and the flow may have
 * been edited since the run.
 */
data class ExecutionStep(
    val logId: String,
    /** Position in the run, from 0. Not [Action.order]: a repeated action appears once per round. */
    val seq: Int,
    val actionId: String,
    val actionType: ActionType,
    /** Nesting level for the UI's indent: 0 = top level, +1 inside each IF/REPEAT/menu branch. */
    val depth: Int,
    /** Round of the innermost enclosing REPEAT, from 0; 0 when not inside one. */
    val iteration: Int,
    val status: ExecutionStatus,
    /**
     * Why it failed, verbatim from the executor. Untranslated — it is engine output, and the
     * language it was produced in is the language it stays in for the life of the row.
     */
    val errorMessage: String?,
    /**
     * A structural remark the UI localizes at render time, as `token` or `token:argument`:
     * `disabled`, `if_true`, `if_false`, `repeat:5`, `menu:Coffee`. Stored as a token rather than
     * a sentence so an old row still reads in the user's language after they switch it.
     */
    val note: String?,
    /** The action's config after variable substitution — only when the user opted into detail. */
    val resolvedConfig: String?,
    val durationMs: Long,
)
