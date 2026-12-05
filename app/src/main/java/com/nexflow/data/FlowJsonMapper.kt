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

import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Condition
import com.nexflow.core.automation.model.Flow as AutomationFlow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.trigger.OnceTrigger
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ConditionJson
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.VariableJson
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Maps a validated export or AI proposal to the domain model. */
fun FlowJson.toDomain(forceDisabled: Boolean = true): AutomationFlow {
    val now = System.currentTimeMillis()
    fun String.toEpochMs() = runCatching {
        java.time.Instant.parse(this).toEpochMilli()
    }.getOrDefault(now)

    return AutomationFlow(
        id = id,
        schemaVersion = schemaVersion,
        name = name,
        description = description,
        author = author,
        icon = icon,
        iconColor = iconColor,
        tags = tags,
        // Security: never trust the `enabled` flag of a flow the user didn't build by hand.
        // An attacker-crafted (or AI-hallucinated) flow must not auto-run SMS/HTTP/file
        // actions the moment it lands; the user enables it explicitly, which also routes
        // through the missing-permission wizard.
        enabled = if (forceDisabled) false else enabled,
        createdAt = createdAt.toEpochMs(),
        updatedAt = now,
        triggers = triggers.map { tj ->
            Trigger(
                id = tj.id,
                type = TriggerType.valueOf(tj.type),
                // A "once" moment from elsewhere is another device's or another day's — already
                // spent. Dropped, so the trigger is armed afresh when the flow is enabled here.
                configJson = JsonObject(tj.config - OnceTrigger.KEY_AT),
            )
        },
        triggerLogic = TriggerLogic.valueOf(triggerLogic),
        conditions = conditions.map { cj ->
            Condition(
                id = cj.id,
                type = cj.type,
                configJson = cj.config,
                negate = cj.negate,
            )
        },
        actions = actions.map(ActionJson::toDomainAction),
        metadata = if (schemaVersion == 2) FlowMetadata(
            requirements = requireNotNull(requirements),
            execution = requireNotNull(execution),
            assets = requireNotNull(assets),
            source = source,
        ) else null,
        variables = variables.map { vj ->
            Variable(
                name = vj.name,
                type = VariableType.valueOf(vj.type),
                // default_value is typed in the file (5, "5", true), but a flow variable holds
                // text, so unwrap a primitive to its content rather than its JSON spelling —
                // otherwise a string default arrives still wrapped in its quotes.
                defaultValue = (vj.defaultValue as? JsonPrimitive)?.contentOrNull
                    ?: vj.defaultValue.toString(),
                askOnRun = vj.askOnRun,
                prompt = vj.prompt,
            )
        },
    )
}

/**
 * domain → FlowJson, the inverse of [toDomain]. Used by export and by the AI assistant's diff,
 * which has to compare a stored flow against the one the model just proposed.
 *
 * Global variable declarations are the caller's job: which globals a flow references is an
 * export concern, and the diff doesn't care.
 */
fun AutomationFlow.toFlowJson(): FlowJson = FlowJson(
    schemaVersion = schemaVersion,
    id = id,
    name = name,
    description = description,
    author = author,
    icon = icon,
    iconColor = iconColor,
    tags = tags,
    enabled = enabled,
    createdAt = java.time.Instant.ofEpochMilli(createdAt).toString(),
    updatedAt = java.time.Instant.ofEpochMilli(updatedAt).toString(),
    triggers = triggers.map {
        val config = if (it.type == TriggerType.TIME) JsonObject(it.configJson - OnceTrigger.KEY_AT) else it.configJson
        TriggerJson(it.id, it.type.name, config)
    },
    triggerLogic = triggerLogic.name,
    conditions = conditions.map {
        ConditionJson(it.id, it.type, it.configJson, it.negate)
    },
    actions = actions.map(Action::toActionJson),
    variables = variables.map { it.toVariableJson(schemaVersion) },
    requirements = metadata?.requirements,
    execution = metadata?.execution,
    assets = metadata?.assets,
    source = metadata?.source,
)

internal fun ActionJson.toDomainAction(): Action = Action(
    id = id,
    type = ActionType.valueOf(type),
    configJson = config,
    order = order,
    enabled = enabled,
    policy = policy,
    origin = origin,
)

internal fun Action.toActionJson(): ActionJson = ActionJson(
    id = id,
    type = type.name,
    config = configJson,
    order = order,
    enabled = enabled,
    policy = policy,
    origin = origin,
)

@OptIn(ExperimentalSerializationApi::class)
internal fun Variable.toVariableJson(schemaVersion: Int): VariableJson {
    val value = if (schemaVersion == 2) {
        when (type) {
            VariableType.STRING -> JsonPrimitive(defaultValue)
            VariableType.INTEGER -> JsonPrimitive(defaultValue.toLong())
            VariableType.BOOLEAN -> JsonPrimitive(defaultValue.toBooleanStrict())
            VariableType.DECIMAL -> JsonUnquotedLiteral(defaultValue.toBigDecimal().toString())
        }
    } else JsonPrimitive(defaultValue)
    return VariableJson(name, type.name, value, askOnRun, prompt)
}
