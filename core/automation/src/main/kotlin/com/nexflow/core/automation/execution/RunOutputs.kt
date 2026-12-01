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
package com.nexflow.core.automation.execution

import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.VariableType

/** Tracks per-run validity independently of the values already stored for a variable. */
internal class RunOutputs(
    private val types: Map<String, VariableType>,
    private val writeGlobal: (suspend (String, String) -> Unit)?,
) {
    private val unavailable = mutableSetOf<String>()

    fun isUnavailable(name: String): Boolean = name in unavailable

    fun supports(name: String, type: VariableType): Boolean =
        types[name] == type && (!name.startsWith(FlowInterpreter.GLOBAL_PREFIX) || writeGlobal != null)

    fun invalidate(name: String) {
        unavailable += name
    }

    suspend fun commit(name: String, value: String, variables: MutableMap<String, String>) {
        require(value.length <= FlowInterpreter.MAX_VARIABLE_LENGTH)
        if (name.startsWith(FlowInterpreter.GLOBAL_PREFIX)) {
            checkNotNull(writeGlobal).invoke(name.removePrefix(FlowInterpreter.GLOBAL_PREFIX), value)
        }
        variables[name] = value
        unavailable.remove(name)
    }
}
