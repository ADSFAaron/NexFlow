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

import android.os.Build
import com.nexflow.BuildConfig
import com.nexflow.FlavorGates
import com.nexflow.core.flowschema.FlowCapabilities
import com.nexflow.core.flowschema.FlowCatalog

internal fun deviceFlowCapabilities(): FlowCapabilities {
    val acceptsTypes = acceptsV2Drafts
    return FlowCapabilities(
        appVersion = BuildConfig.VERSION_NAME,
        flavor = BuildConfig.FLAVOR,
        androidApi = Build.VERSION.SDK_INT,
        currentSchema = if (acceptsTypes) 2 else 1,
        acceptedSchemas = if (acceptsTypes) listOf(1, 2) else listOf(1),
        typedActions = if (acceptsTypes) FlavorGates.TYPED_ACTIONS.map { it.name }.sorted() else emptyList(),
        typedLocators = if (acceptsTypes) listOf("NODE", "POINT", "OCR", "IMAGE") else emptyList(),
        typedCapabilities = if (acceptsTypes) listOf(
            "ui.foreground", "ui.gestures", "ui.global_actions", "ui.nodes",
            "ui.screenshot", "ui.ocr.latin", "ui.ocr.zh", "ui.template",
        ) else emptyList(),
        typedWindowTypes = if (acceptsTypes) listOf("APP") else emptyList(),
        actionCatalog = FlowCatalog.bundled,
        typedLocatorsByAction = if (acceptsTypes) FlavorGates.TYPED_ACTIONS.associate { action ->
            action.name to when (action.name) {
                "UI_TAP" -> listOf("NODE", "POINT")
                "UI_QUERY" -> listOf("NODE", "OCR")
                "UI_WAIT", "UI_ASSERT" -> listOf("NODE", "OCR", "IMAGE")
                "TEXT_TRANSFORM" -> emptyList()
                else -> listOf("NODE")
            }
        } else emptyMap(),
    )
}
