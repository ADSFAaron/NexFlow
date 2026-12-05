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
package com.nexflow.data.store

import com.nexflow.core.flowschema.StoreJson
import com.nexflow.data.local.dao.StoreInstallDao
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import javax.inject.Inject
import javax.inject.Singleton

/** Looks up the [SecretMask] of an installed flow. A flow that did not come from the store has none. */
@Singleton
class StoreSecrets @Inject constructor(private val installs: StoreInstallDao) {

    suspend fun maskFor(flowId: String): SecretMask {
        val record = installs.find(flowId) ?: return SecretMask.NONE
        return maskOf(record.setupValues, record.secretIds)
    }

    companion object {
        /** Unreadable stored JSON means no mask rather than a crash in the run, export or chat that asked. */
        fun maskOf(setupValuesJson: String, secretIdsJson: String): SecretMask = runCatching {
            val values = StoreJson.json.decodeFromString(MapSerializer(String.serializer(), String.serializer()), setupValuesJson)
            val ids = StoreJson.json.decodeFromString(ListSerializer(String.serializer()), secretIdsJson)
            SecretMask(ids.mapNotNull { id -> values[id]?.let { id to it } }.toMap())
        }.getOrDefault(SecretMask.NONE)
    }
}
