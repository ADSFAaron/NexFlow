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
package com.nexflow.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import com.nexflow.data.local.entity.StoreInstallEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StoreInstallDao {
    @Upsert
    suspend fun upsert(install: StoreInstallEntity)

    @Query("SELECT * FROM store_installs WHERE flow_id = :flowId")
    suspend fun find(flowId: String): StoreInstallEntity?

    @Query("SELECT * FROM store_installs")
    suspend fun all(): List<StoreInstallEntity>

    @Query("SELECT * FROM store_installs WHERE slug = :slug ORDER BY install_seq")
    suspend fun findBySlug(slug: String): List<StoreInstallEntity>

    /** Drives the store list's "installed" and "update available" marks. */
    @Query("SELECT * FROM store_installs ORDER BY installed_at DESC")
    fun observeAll(): Flow<List<StoreInstallEntity>>

    /**
     * Highest copy number still installed for [slug], or 0. Only a lower bound for the next copy:
     * a deleted copy's row is gone but its global variables may have been kept, so the install
     * step also has to skip prefixes that are still in use.
     */
    @Query("SELECT COALESCE(MAX(install_seq), 0) FROM store_installs WHERE slug = :slug")
    suspend fun maxInstallSeq(slug: String): Int

    /** Records that the store withdrew [slug] and the user has been told, so it is not acted on twice. */
    @Query("UPDATE store_installs SET revoked_handled = 1, revoked_reason = :reason WHERE slug = :slug")
    suspend fun markRevoked(slug: String, reason: String)
}
