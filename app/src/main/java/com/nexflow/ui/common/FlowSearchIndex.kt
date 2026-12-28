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
package com.nexflow.ui.common

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.ui.flows.detail.config.info
import com.nexflow.ui.flows.detail.config.kind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The [FlowSearchEntry] of each of [flows], in the language on screen. App names are looked up off
 * the main thread and arrive a moment later.
 */
@Composable
fun rememberFlowSearchIndex(flows: List<Flow>): List<FlowSearchEntry> {
    val context = LocalContext.current
    // The labels are resources: a change of language has to rebuild them.
    val configuration = LocalConfiguration.current
    val packages = remember(flows) { flows.flatMapTo(mutableSetOf()) { FlowSearch.packagesOf(it) } }
    val appNames by produceState(emptyMap<String, String>(), packages) {
        value = withContext(Dispatchers.IO) { appNames(context.packageManager, packages) }
    }
    return remember(flows, appNames, configuration) { flowSearchIndex(context, flows, appNames) }
}

/** Installed apps only; a package that is not in the map is searched by its package name. */
private fun appNames(packageManager: PackageManager, packages: Set<String>): Map<String, String> =
    packages.mapNotNull { packageName ->
        runCatching {
            val info = packageManager.getApplicationInfo(packageName, 0)
            packageName to packageManager.getApplicationLabel(info).toString()
        }.getOrNull()
    }.toMap()

fun flowSearchIndex(context: Context, flows: List<Flow>, appNames: Map<String, String>): List<FlowSearchEntry> {
    // info() builds a type's whole editor, so ask once per type.
    val labels = mutableMapOf<Any, String?>()
    return flows.map { flow ->
        val conditions = flow.conditions.mapNotNull { condition ->
            labels.getOrPut("condition:${condition.type}") {
                ConditionType.fromId(condition.type)?.info(context)?.label
            }
        }
        val actions = flow.actions
            .filterNot { it.type in STRUCTURAL_ACTIONS }
            .map { action ->
                val kind = action.kind
                labels.getOrPut(kind) { kind.info(context).label }.orEmpty()
            }
        FlowSearchEntry(
            flow = flow,
            triggers = flow.triggers.map { trigger ->
                trigger.type to labels.getOrPut(trigger.type) { trigger.type.info(context).label }.orEmpty()
            },
            steps = conditions + actions,
            apps = FlowSearch.packagesOf(flow).map { appNames[it] ?: it },
        )
    }
}
