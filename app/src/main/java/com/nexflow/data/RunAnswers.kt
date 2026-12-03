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

import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.FlowRepository

/** The variables a manual run should ask for, in the order the flow declares them. */
val Flow.askedVariables get() = variables.filter { it.askOnRun }

/** Whether [value] can be stored as a variable of [type] — the same rule a v2 file enforces. */
fun isValidAnswer(type: VariableType, value: String): Boolean = when (type) {
    VariableType.STRING -> true
    VariableType.INTEGER -> value.trim().toLongOrNull() != null
    VariableType.DECIMAL -> value.trim().toBigDecimalOrNull() != null && 'e' !in value.lowercase()
    VariableType.BOOLEAN -> value.trim().lowercase() in setOf("true", "false")
}

/**
 * The answers become the variables' values for this run and stay as the pre-filled answers
 * next time — the plate you entered yesterday is usually today's too.
 */
fun Flow.withRunAnswers(answers: Map<String, String>): Flow = copy(
    variables = variables.map { v ->
        val answer = answers[v.name]?.takeIf { v.askOnRun && isValidAnswer(v.type, it) }
        if (answer == null) v else v.copy(defaultValue = if (v.type == VariableType.STRING) answer else answer.trim())
    },
)

suspend fun FlowRepository.saveRunAnswers(flowId: String, answers: Map<String, String>) {
    if (answers.isEmpty()) return
    updateExisting(flowId) { it.withRunAnswers(answers).copy(updatedAt = System.currentTimeMillis()) }
}
