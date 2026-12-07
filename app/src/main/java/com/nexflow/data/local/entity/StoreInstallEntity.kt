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
package com.nexflow.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Where a flow came from in the Flow Store (docs/flow-store/DESIGN.md, P3).
 *
 * One row per installed copy, keyed by the flow it created; deleting the flow deletes the row.
 * [slug] is not unique: installing the same store flow twice is allowed, and [installSeq] tells
 * the copies apart (it is the `_<n>` in their global-variable prefix).
 */
@Entity(
    tableName = "store_installs",
    foreignKeys = [ForeignKey(
        entity = FlowEntity::class,
        parentColumns = ["id"],
        childColumns = ["flow_id"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("slug")],
)
data class StoreInstallEntity(
    @PrimaryKey @ColumnInfo(name = "flow_id") val flowId: String,
    val slug: String,
    /** 1 for the first copy of [slug]; later copies count up. */
    @ColumnInfo(name = "install_seq") val installSeq: Int,
    /** The store version installed; updates (P4) compare against it. */
    val version: Int,
    /** JSON object of setup id → value the user entered. Secret values are kept as entered. */
    @ColumnInfo(name = "setup_values") val setupValues: String,
    /** JSON array of the setup ids whose values are secret (tokens, keys): hidden from export, AI and logs. */
    @ColumnInfo(name = "secret_ids", defaultValue = "'[]'") val secretIds: String = "[]",
    /**
     * Hash of the flow as installed, with every setup-owned field blanked, so a later hash of the
     * flow tells whether the user changed it beyond the setup values (P4 updates only unmodified flows).
     */
    @ColumnInfo(name = "content_fingerprint") val contentFingerprint: String,
    /**
     * JSON array of the setup targets (`kind`, `item`, `key`) this copy was installed with. The
     * fingerprint blanks exactly these, and the store's meta only describes the *latest* version,
     * so an update has to remember the old version's targets itself.
     *
     * Null for a copy installed before this was recorded (1.9.0): the targets are unknown, which is
     * not the same as `[]` (a flow with nothing to fill in). The updater then works them out from
     * the store's current meta.
     */
    @ColumnInfo(name = "setup_targets") val setupTargets: String? = null,
    /**
     * The state before the last store update or restore, as a `StoreUpdater.Snapshot` JSON, for
     * "restore vN" (P4). Null until one happens.
     */
    @ColumnInfo(name = "previous_flow_json") val previousFlowJson: String? = null,
    @ColumnInfo(name = "installed_at") val installedAt: Long,
    /** Set once a revocation of [slug] has been acted on, so it is not acted on again (P4). */
    @ColumnInfo(name = "revoked_handled") val revokedHandled: Boolean = false,
    /**
     * Why the store withdrew [slug] (`malicious` or `broken`), kept so the flow's page can keep
     * saying so after the notification is gone. Null while the flow has not been withdrawn.
     */
    @ColumnInfo(name = "revoked_reason") val revokedReason: String? = null,
)
