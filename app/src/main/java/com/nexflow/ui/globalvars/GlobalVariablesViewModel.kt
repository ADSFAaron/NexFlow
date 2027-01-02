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
package com.nexflow.ui.globalvars

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.renameVariableReferences
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
class GlobalVariablesViewModel @Inject constructor(
    private val repository: GlobalVariableRepository,
    private val flows: FlowRepository,
) : ViewModel() {

    val variables: StateFlow<List<GlobalVariable>> = repository.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _flowsUpdated = MutableSharedFlow<Int>(extraBufferCapacity = 1)

    /** How many flows a rename just rewrote; nothing is sent when none used the variable. */
    val flowsUpdated: SharedFlow<Int> = _flowsUpdated.asSharedFlow()

    /**
     * Create or update a global variable. On create, currentValue starts at the default;
     * on edit we preserve the running value unless the caller reset it.
     */
    fun save(originalName: String?, variable: GlobalVariable) {
        viewModelScope.launch {
            // Leaving the page must not stop a rename halfway through the flows.
            val updated = withContext(NonCancellable) {
                repository.save(variable, originalName)
                if (originalName == null || originalName == variable.name) 0
                else renameInFlows(originalName, variable.name)
            }
            if (updated > 0) _flowsUpdated.emit(updated)
        }
    }

    private suspend fun renameInFlows(from: String, to: String): Int {
        val old = FlowInterpreter.GLOBAL_PREFIX + from
        val new = FlowInterpreter.GLOBAL_PREFIX + to
        return flows.observeAll().first()
            .filter { it.renameVariableReferences(old, new) != it }
            .count { flow -> flows.updateExisting(flow.id) { it.renameVariableReferences(old, new) } }
    }

    fun delete(name: String) {
        viewModelScope.launch { repository.delete(name) }
    }

    /** The undo of [delete]. A variable made under the same name since then is left alone. */
    fun restore(variable: GlobalVariable) {
        viewModelScope.launch {
            if (variable.name !in repository.currentValues()) repository.save(variable)
        }
    }

    fun resetToDefault(variable: GlobalVariable) {
        viewModelScope.launch { repository.updateValue(variable.name, variable.defaultValue) }
    }
}
