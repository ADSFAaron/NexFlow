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
package com.nexflow.core.automation.executor

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.TextOperation
import com.nexflow.core.flowschema.TextTransformConfig
import com.nexflow.core.flowschema.V2Actions
import kotlinx.coroutines.currentCoroutineContext

/** Pure literal text processing and exact decimal normalization. */
internal object TextTransformExecutor : ActionPreflight {
    override val supportedType = ActionType.TEXT_TRANSFORM

    override fun rejection(flow: Flow, action: Action): String? {
        val config = decode(action)
        return when {
            flow.schemaVersion != 2 || flow.metadata == null -> message("FLOW_FORMAT")
            config == null || !config.hasValidParameters() -> message("CONFIG")
            action.policy != null && action.policy != ActionPolicy() -> message("POLICY")
            else -> null
        }
    }

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val config = decode(action)?.takeIf { it.hasValidParameters() }
            // Self-guarding: there is no whole-flow preflight, and an empty `find` would never advance.
            ?: return ActionResult.Failure(message("CONFIG"))
        val outputs = currentCoroutineContext()[RunContext]?.outputs
            ?: return ActionResult.Failure(message("NO_RUN_CONTEXT"))
        val variable = config.outputVariable
        val type = if (config.operation == TextOperation.PARSE_NUMBER) VariableType.DECIMAL else VariableType.STRING
        outputs.invalidate(variable)
        if (!outputs.supports(variable, type)) return ActionResult.Failure(message("OUTPUT_TYPE"))
        if (config.input.length > FlowInterpreter.MAX_VARIABLE_LENGTH) {
            return ActionResult.Failure(message("INPUT_TOO_LARGE"))
        }
        val result = when (config.operation) {
            TextOperation.TRIM -> config.input.trim()
            TextOperation.REPLACE_LITERAL ->
                replaceBounded(config.input, checkNotNull(config.find), checkNotNull(config.replacement))
            TextOperation.PARSE_NUMBER -> parseNumber(config)
        } ?: return ActionResult.Failure(message("INVALID_INPUT"))
        outputs.commit(variable, result, variables)
        return ActionResult.Success
    }

    private fun decode(action: Action): TextTransformConfig? = try {
        V2Actions.decode(action.type.name, action.configJson, "/actions/${action.id}/config") as TextTransformConfig
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun TextTransformConfig.hasValidParameters(): Boolean {
        val replace = find != null || replacement != null
        val parse = decimalSeparator != null || groupingSeparator != null || prefix != null || suffix != null
        return when (operation) {
            TextOperation.TRIM -> !replace && !parse
            TextOperation.REPLACE_LITERAL -> !parse && !find.isNullOrEmpty() && replacement != null
            TextOperation.PARSE_NUMBER -> !replace && validSeparator(decimalSeparator) &&
                (groupingSeparator == null || validSeparator(groupingSeparator) && groupingSeparator != decimalSeparator)
        }
    }

    private fun validSeparator(separator: String?) =
        separator?.singleOrNull()?.let { !it.isDigit() && it !in "+-" && !it.isISOControl() } == true

    private fun parseNumber(config: TextTransformConfig): String? {
        val prefix = config.prefix.orEmpty()
        val suffix = config.suffix.orEmpty()
        val input = config.input
        if (prefix.length > input.length || suffix.length > input.length - prefix.length ||
            !input.startsWith(prefix) || !input.endsWith(suffix)
        ) return null

        val number = input.substring(prefix.length, input.length - suffix.length)
        val sign = number.firstOrNull()?.takeIf { it == '-' || it == '+' }
        val unsigned = if (sign == null) number else number.drop(1)
        val decimal = checkNotNull(config.decimalSeparator).single()
        val parts = unsigned.split(decimal, limit = 3)
        if (parts.size > 2 || parts.getOrNull(1)?.allDigits() == false) return null
        val integer = parts.first()
        val grouping = config.groupingSeparator?.singleOrNull()
        val groups = if (grouping == null) listOf(integer) else integer.split(grouping)
        if (!groups.all { it.allDigits() } ||
            groups.size > 1 && (groups.first().length > 3 || groups.drop(1).any { it.length != 3 })
        ) return null

        return buildString {
            if (sign == '-') append(sign)
            groups.forEach { append(it) }
            parts.getOrNull(1)?.let { append('.').append(it) }
        }
    }

    private fun String.allDigits(): Boolean = isNotEmpty() && all { it in '0'..'9' }

    private fun replaceBounded(input: String, find: String, replacement: String): String? {
        val output = StringBuilder(input.length)
        var start = 0
        while (true) {
            val index = input.indexOf(find, start)
            val end = if (index >= 0) index else input.length
            val extra = if (index >= 0) replacement.length else 0
            if (output.length.toLong() + end - start + extra > FlowInterpreter.MAX_VARIABLE_LENGTH) return null
            output.append(input, start, end)
            if (index < 0) return output.toString()
            output.append(replacement)
            start = index + find.length
        }
    }

    private fun message(reason: String) = LogText.of("text_transform_failed", reason)
}
