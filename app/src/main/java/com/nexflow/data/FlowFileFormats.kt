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

/**
 * Whether this build keeps v2 flows in its own database: the ones the user records on this phone.
 * Only the github flavor has the UI executors a v2 flow needs; play cannot run one, so it never
 * stores one.
 */
internal val storesRecordedFlows: Boolean
    get() = BuildConfig.FLAVOR == "github"

/**
 * Whether a v2 `.flow` file can be imported: wherever a v2 flow can be stored. The import review
 * and the schema validator still apply, so a shared file is checked the same as any other.
 */
internal val acceptsV2Imports: Boolean
    get() = storesRecordedFlows

/** Allows draft testing on the separate GitHub debug app used for physical-device acceptance. */
internal val acceptsV2Drafts: Boolean
    get() = BuildConfig.DEBUG && BuildConfig.FLAVOR == "github" &&
        BuildConfig.APPLICATION_ID.endsWith(".uitest")
