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

/**
 * Whether this build can store, import and run v2 flows (`schema_version: 2`: recorded UI steps).
 * It is the one gate for all of them, and the file's own `schema_version` is the only thing that
 * says which kind a flow is. Only the github flavor has the UI executors a v2 flow needs; play
 * cannot run one, so it never stores one.
 */
internal val supportsV2Flows: Boolean
    get() = BuildConfig.FLAVOR == "github"
