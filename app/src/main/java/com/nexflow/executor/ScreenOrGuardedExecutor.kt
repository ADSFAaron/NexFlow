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

import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionPreflight
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.ScreenGestures

/** One UI action type, two ways of running it; see [ScreenGestures]. */
class ScreenOrGuardedExecutor(
    private val screen: ActionExecutor,
    private val guarded: ActionPreflight,
) : ActionPreflight {
    override val supportedType = guarded.supportedType

    override fun rejection(flow: Flow, action: Action): String? =
        if (action.isScreenGesture) null else guarded.rejection(flow, action)

    override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult =
        (if (action.isScreenGesture) screen else guarded).execute(action, variables)

    private val Action.isScreenGesture get() = ScreenGestures.matches(type.name, configJson)
}
