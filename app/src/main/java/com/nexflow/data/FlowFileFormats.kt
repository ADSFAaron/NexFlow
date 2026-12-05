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

import com.nexflow.BuildConfig

internal const val FLOW_PACK_MIME = "application/vnd.nexflow.flowpack+zip"

/** Allows draft testing on the separate GitHub debug app used for physical-device acceptance. */
internal val acceptsV2Drafts: Boolean
    get() = BuildConfig.DEBUG && BuildConfig.FLAVOR == "github" &&
        BuildConfig.APPLICATION_ID.endsWith(".uitest")
