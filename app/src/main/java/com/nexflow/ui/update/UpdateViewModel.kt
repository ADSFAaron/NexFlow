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
package com.nexflow.ui.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.update.UpdateChecker
import com.nexflow.update.UpdateInfo
import com.nexflow.update.UpdateState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The Flows page's banner and the About page's update rows share one checker, so they agree. */
@HiltViewModel
class UpdateViewModel @Inject constructor(
    private val checker: UpdateChecker,
) : ViewModel() {
    val state: StateFlow<UpdateState> = checker.state
    val banner: StateFlow<UpdateInfo?> = checker.banner
    val autoCheckEnabled: StateFlow<Boolean> = checker.autoCheckEnabled
    val autoCheckConfigurable: Boolean get() = checker.autoCheckConfigurable
    val managedExternally: Boolean get() = checker.managedExternally

    fun checkNow() {
        viewModelScope.launch { checker.checkNow() }
    }

    fun skip(info: UpdateInfo) = checker.skip(info.id)

    fun setAutoCheckEnabled(enabled: Boolean) = checker.setAutoCheckEnabled(enabled)
}
