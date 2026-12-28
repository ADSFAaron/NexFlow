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
package com.nexflow.executor

import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.ui.menu.MenuPickerBridge
import com.nexflow.ui.menu.Prompter
import kotlinx.coroutines.currentCoroutineContext
import javax.inject.Inject

/** Asks the user to type something and stores the answer in a variable of this run. */
class AskInputActionExecutor @Inject constructor(
    private val prompter: Prompter,
) : ActionExecutor {

    override val supportedType: ActionType = ActionType.ASK_INPUT

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
        val name = action.config[KEY_OUTPUT]?.trim().orEmpty()
        if (name.isEmpty()) return ActionResult.Failure(LogText.of("ask_no_variable"))
        // What someone types belongs to this run; a global is shared by every flow.
        if (name.startsWith(FlowInterpreter.GLOBAL_PREFIX)) {
            return ActionResult.Failure(LogText.of("ask_global_variable", name))
        }
        val request = MenuPickerBridge.Request.TextInput(
            title = action.config["title"].orEmpty(),
            flowName = currentCoroutineContext()[RunContext]?.flow?.name.orEmpty(),
            initial = action.config["default_value"].orEmpty(),
            numeric = action.config["input_type"] == INPUT_NUMBER,
        )
        return when (val answer = prompter.ask(request)) {
            is MenuPickerBridge.Answer.Chosen -> {
                variables[name] = if (request.numeric) answer.option.trim() else answer.option
                ActionResult.Success
            }
            MenuPickerBridge.Answer.Dismissed -> ActionResult.Skipped(FlowInterpreter.NOTE_INPUT_CANCELLED)
            MenuPickerBridge.Answer.TimedOut -> ActionResult.Skipped(FlowInterpreter.NOTE_INPUT_TIMED_OUT)
        }
    }

    companion object {
        const val KEY_OUTPUT = "output_variable"
        const val INPUT_TEXT = "TEXT"
        const val INPUT_NUMBER = "NUMBER"
    }
}
