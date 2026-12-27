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
package com.nexflow.ai

import com.nexflow.BuildConfig
import com.nexflow.FlavorFeatures
import com.nexflow.data.supportsUiSteps
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.LegacyFlowUpgrade
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.core.flowschema.typedConfig
import com.nexflow.ui.common.FlowIcons
import com.nexflow.validation.FlowConfigValidator
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import java.time.Instant
import java.util.UUID

/**
 * Maps `create_flow` function-call arguments into a [FlowJson] the app owns: the AI supplies
 * only names, types, and config; ids, timestamps, order, and the disabled flag are injected
 * here so they can never be wrong.
 *
 * Catalog errors are returned to the provider so it can repair a proposal before it is saved.
 */
object FlowDraftMapper {

    data class DraftResult(val flow: FlowJson?, val errors: List<String>) {
        val isValid: Boolean get() = flow != null && errors.isEmpty()
    }

    /**
     * @param knownGlobals names of the global variables that exist on this device. A generated
     *   SET_VARIABLE writing any other `g:` name is an error, not a new global — the engine
     *   refuses to run it, so it has to go back to Gemini for repair instead of shipping.
     * @param isInstalled whether a package name is real on this device. A made-up one is
     *   well-formed, so without this it passes validation and the flow only fails when it runs.
     * @param base the flow being revised; its screen steps, conditions, variables and run settings
     *   are carried over.
     */
    fun fromArgs(
        args: JsonObject,
        knownGlobals: Set<String> = emptySet(),
        isInstalled: (String) -> Boolean = { true },
        base: FlowJson? = null,
    ): DraftResult {
        val kept = base?.actions.orEmpty().filter { AssistantSteps.isKept(it.type, it.config) }.associateBy { it.id }
        val errors = mutableListOf<String>()

        val name = args.stringValue("name")?.trim().orEmpty()
        if (name.isBlank()) errors += "name: must not be blank"
        val description = args.stringValue("description")?.trim().orEmpty()
        val triggerLogic = args.stringValue("trigger_logic")?.uppercase() ?: "ANY"
        if (triggerLogic !in listOf("ANY", "ALL")) errors += "trigger_logic: must be ANY or ALL"

        val triggers = (args["triggers"] as? JsonArray).orEmpty()
            .mapIndexedNotNull { i, element -> parseTrigger(element, i, isInstalled, errors) }
            .map { it.copy(config = typedConfig(it.config, FlowCatalog.bundled.triggers[it.type])) }
        if (triggers.isEmpty()) errors += "triggers: at least one trigger is required"

        val actions = (args["actions"] as? JsonArray).orEmpty()
            .mapIndexedNotNull { i, element ->
                if ((element as? JsonObject)?.stringValue("type")?.uppercase() == AssistantSteps.KEPT) {
                    keptAction(element, i, kept, errors)
                } else {
                    parseAction(element, i, isInstalled, errors)?.stored()
                }
            }
        if (actions.isEmpty()) errors += "actions: at least one action is required"
        kept.keys.forEach { id ->
            if (actions.count { it.id == id } != 1) {
                errors += "actions: send ${AssistantSteps.KEPT} with ${AssistantSteps.REF} \"$id\" exactly once"
            }
        }

        errors += validateMenuMarkers(actions)
        errors += validateGlobalWrites(actions, knownGlobals)
        errors += validateAnswerTargets(actions)

        val icon = parseIcon(args.stringValue("icon"), errors)
        val iconColor = parseIconColor(args.stringValue("icon_color"), errors)

        if (errors.isNotEmpty()) return DraftResult(flow = null, errors = errors)

        val now = Instant.now().toString()
        val draft = FlowJson(
            schemaVersion = 2,
            id = UUID.randomUUID().toString(),
            name = name.take(100),
            description = description.take(2000),
            author = null,
            // null = the assistant gave none. A new flow then gets the app's default look, and
            // revising an existing one keeps what it has (see FlowEditMerge).
            icon = icon,
            iconColor = iconColor,
            tags = emptyList(),
            enabled = false,
            createdAt = now,
            updatedAt = now,
            triggers = triggers,
            triggerLogic = triggerLogic,
            conditions = base?.conditions.orEmpty(),
            actions = actions,
            variables = base?.variables.orEmpty(),
            execution = base?.execution ?: FlowExecution(),
            source = base?.source,
        )
        val flow = draft.copy(requirements = FlowCatalog.bundled.requirementsFor(draft))

        val schemaErrors = FlowSchemaValidator.validate(
            flow,
            flavor = BuildConfig.FLAVOR,
            appVersion = BuildConfig.VERSION_NAME,
        ).filter { it.isError }.map { "${it.field}: ${it.message}" }
        return DraftResult(flow = flow.takeIf { schemaErrors.isEmpty() }, errors = schemaErrors)
    }

    /**
     * A catalog key, or an error that names real ones: an unknown key is sent back to the model
     * like any other validation error, and a handful of search hits is usually enough for it to
     * fix the guess in one round ("car" → `directions_car`) instead of guessing again.
     */
    private fun parseIcon(raw: String?, errors: MutableList<String>): String? {
        val key = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        FlowIcons.canonicalKey(key)?.let { return it }
        // Whole-word hits first ("pizza" → `local_pizza`), then any substring: the catalog is
        // alphabetical, so a bare substring search would bury the likely one under `piz…` noise.
        val close = FlowIcons.search(key)
            .sortedBy { key.lowercase() !in it.split('_') }
            .take(ICON_SUGGESTIONS)
        errors += "icon: unknown icon \"$key\". " +
            if (close.isEmpty()) {
                "Use a Material Icons (Outlined) name in snake_case, e.g. ${AiCatalog.COMMON_ICON_KEYS.take(6).joinToString()}."
            } else {
                "Did you mean one of: ${close.joinToString()}?"
            }
        return null
    }

    private fun parseIconColor(raw: String?, errors: MutableList<String>): String? {
        val name = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        FlowIcons.colorHex(name)?.let { return it }
        errors += "icon_color: unknown colour \"$name\". Valid: ${FlowIcons.colorNames.joinToString()}"
        return null
    }

    private fun parseTrigger(
        element: JsonElement,
        index: Int,
        isInstalled: (String) -> Boolean,
        errors: MutableList<String>,
    ): TriggerJson? {
        val obj = element as? JsonObject
            ?: return null.also { errors += "triggers[$index]: must be an object" }
        val typeName = obj.stringValue("type")?.uppercase().orEmpty()
        val type = runCatching { TriggerType.valueOf(typeName) }.getOrNull()
            ?.takeIf { it !in FlavorFeatures.hiddenTriggerTypes }
            ?: return null.also {
                errors += "triggers[$index].type: unknown trigger type \"$typeName\". " +
                    "Valid: ${
                        TriggerType.entries.filter { it !in FlavorFeatures.hiddenTriggerTypes }
                            .joinToString(",") { it.name }
                    }"
            }
        val config = parseConfig(obj["config"], "triggers[$index].config", errors)
        errors += FlowConfigValidator(isInstalled).trigger(type, config, "triggers[$index]")
        return TriggerJson(id = UUID.randomUUID().toString(), type = type.name, config = config)
    }

    private fun parseAction(
        element: JsonElement,
        index: Int,
        isInstalled: (String) -> Boolean,
        errors: MutableList<String>,
    ): ActionJson? {
        val obj = element as? JsonObject
            ?: return null.also { errors += "actions[$index]: must be an object" }
        val typeName = obj.stringValue("type")?.uppercase().orEmpty()
        val screen = AssistantSteps.screenType(typeName)?.takeIf { supportsUiSteps }
        val type = runCatching { ActionType.valueOf(screen ?: typeName) }.getOrNull()
            ?.takeIf { screen != null || it !in FlavorFeatures.hiddenActionTypes }
            ?: return null.also {
                val screenNames = if (supportsUiSteps) LegacyFlowUpgrade.screenStepNames.keys else emptySet()
                errors += "actions[$index].type: unknown action type \"$typeName\". " +
                    "Valid: ${
                        (ActionType.entries.filter { it !in FlavorFeatures.hiddenActionTypes }.map { it.name } +
                            screenNames).joinToString(",")
                    }"
            }
        val config = parseConfig(obj["config"], "actions[$index].config", errors)
        errors += if (screen == null) {
            FlowConfigValidator(isInstalled).action(type, config, "actions[$index]")
        } else {
            val allowed = ScreenGestures.keys(screen)
            (config.keys - allowed).map { "actions[$index].config: unknown key \"$it\". Allowed: ${allowed.joinToString(",")}" }
        }
        return ActionJson(
            id = UUID.randomUUID().toString(),
            type = if (screen == null) type.name else typeName,
            config = config,
            order = index,
            // A step the user switched off stays off when the assistant revises the flow: it is
            // shown to the model as "(disabled)" and may send that back as `enabled: false`.
            enabled = (obj["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true,
        )
    }

    private fun keptAction(
        element: JsonObject,
        index: Int,
        kept: Map<String, ActionJson>,
        errors: MutableList<String>,
    ): ActionJson? {
        val ref = parseConfig(element["config"], "actions[$index].config", errors).stringValue(AssistantSteps.REF)
        val original = kept[ref] ?: return null.also {
            errors += "actions[$index]: no ${AssistantSteps.KEPT} has ${AssistantSteps.REF} \"$ref\""
        }
        return original.copy(order = index, enabled = (element["enabled"] as? JsonPrimitive)?.booleanOrNull ?: original.enabled)
    }

    /** A step as a flow stores it: typed values, and the coordinate steps as UI actions. */
    private fun ActionJson.stored(): ActionJson {
        val screen = AssistantSteps.screenType(type)
            ?: return copy(config = typedConfig(config, FlowCatalog.bundled.actions[type]))
        val text = config.mapValues { (_, value) -> (value as? JsonPrimitive)?.contentOrNull ?: value.toString() }
        return copy(type = screen, config = JsonObject(ScreenGestures.complete(screen, text).mapValues { JsonPrimitive(it.value) }))
    }

    // `config` is declared to Gemini as a JSON-encoded string (see AiTools), but tolerate a
    // real object too — models don't always follow the declared shape.
    private fun parseConfig(
        element: JsonElement?,
        field: String,
        errors: MutableList<String>,
    ): JsonObject = when (element) {
        null -> JsonObject(emptyMap())
        is JsonObject -> element
        is JsonPrimitive -> {
            val text = element.contentOrNull?.trim().orEmpty()
            if (text.isEmpty() || text == "{}") {
                JsonObject(emptyMap())
            } else {
                runCatching { Json.parseToJsonElement(text).jsonObject }.getOrElse {
                    errors += "$field: not a valid JSON object string"
                    JsonObject(emptyMap())
                }
            }
        }
        else -> {
            errors += "$field: must be a JSON object (encoded as string)"
            JsonObject(emptyMap())
        }
    }

    // FlowSchemaValidator covers IF/REPEAT balance; menu markers are app-level.
    private fun validateMenuMarkers(actions: List<ActionJson>): List<String> {
        val errors = mutableListOf<String>()
        var menuDepth = 0
        actions.forEach { action ->
            when (action.type) {
                "SHOW_MENU" -> menuDepth++
                "MENU_CASE" -> if (menuDepth <= 0) errors += "actions: MENU_CASE outside SHOW_MENU…END_MENU"
                "END_MENU" -> {
                    menuDepth--
                    if (menuDepth < 0) errors += "actions: unexpected END_MENU"
                }
            }
        }
        if (menuDepth > 0) errors += "actions: unclosed SHOW_MENU (missing END_MENU)"
        return errors
    }

    /** ASK_INPUT and IMAGE_EDIT only fill a variable of the running flow. */
    private fun validateAnswerTargets(actions: List<ActionJson>): List<String> =
        actions.withIndex()
            .filter { (_, a) -> a.type == "ASK_INPUT" || a.type == "IMAGE_EDIT" }
            .mapNotNull { (i, a) ->
                val target = (a.config["output_variable"] as? JsonPrimitive)?.contentOrNull?.trim()
                when {
                    target.isNullOrEmpty() ->
                        "actions[$i].config.output_variable: required, it names the variable that receives the result."
                    target.startsWith(FlowInterpreter.GLOBAL_PREFIX) ->
                        "actions[$i].config.output_variable: must be a plain flow variable, not \"$target\"."
                    else -> null
                }
            }

    /** SET_VARIABLE may create a local variable on the fly, but never a global. */
    private fun validateGlobalWrites(actions: List<ActionJson>, knownGlobals: Set<String>): List<String> =
        actions.withIndex()
            .filter { (_, a) -> a.type == "SET_VARIABLE" }
            .mapNotNull { (i, a) ->
                val target = (a.config["variable_name"] as? JsonPrimitive)?.contentOrNull?.trim()
                    ?: return@mapNotNull null
                val prefix = FlowInterpreter.GLOBAL_PREFIX
                if (!target.startsWith(prefix)) return@mapNotNull null
                val bare = target.removePrefix(prefix)
                if (bare in knownGlobals) return@mapNotNull null
                "actions[$i].config.variable_name: global variable \"$target\" does not exist. " +
                    "Existing globals: ${
                        knownGlobals.joinToString(", ") { "$prefix$it" }.ifEmpty { "(none)" }
                    }. Use a local variable name (no \"$prefix\" prefix) instead."
            }

    private const val ICON_SUGGESTIONS = 8

    private fun JsonObject.stringValue(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonArray?.orEmpty(): List<JsonElement> = this?.toList() ?: emptyList()
}
