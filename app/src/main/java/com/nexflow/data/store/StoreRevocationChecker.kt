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

import android.content.Context
import androidx.core.content.edit
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.StoreRevoked
import com.nexflow.data.local.dao.StoreInstallDao
import com.nexflow.data.local.entity.StoreInstallEntity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Acts on the store's revocation list (docs/flow-store/DESIGN.md, P4): a flow the store withdrew
 * as `malicious` is switched off and the user told; one withdrawn as `broken` is only reported.
 *
 * The list is part of the signed index, so this reuses [FlowStoreClient.loadIndex] (conditional
 * request, signature and replay checks included) rather than fetching anything of its own.
 *
 * It runs only when the app is opened (see MainActivity), never from a background process start:
 * the app makes no network request nobody is looking at. Even then it asks at most every
 * [INTERVAL_MS], and not at all while nothing from the store is installed. A failure is silent —
 * the next opening tries again.
 */
@Singleton
class StoreRevocationChecker internal constructor(
    private val loadIndex: suspend () -> StoreIndexLoad,
    private val installs: StoreInstallDao,
    private val flows: FlowRepository,
    private val tell: (flowName: String, malicious: Boolean) -> Unit,
    private val lastCheck: LastCheck,
    private val clock: () -> Long,
) {
    @Inject
    constructor(
        client: FlowStoreClient,
        installs: StoreInstallDao,
        flows: FlowRepository,
        notifier: StoreRevocationNotifier,
        @ApplicationContext context: Context,
    ) : this(
        loadIndex = client::loadIndex,
        installs = installs,
        flows = flows,
        tell = notifier::show,
        lastCheck = PrefsLastCheck(context),
        clock = System::currentTimeMillis,
    )

    /** When the store was last read successfully for this, in epoch millis; 0 for never. */
    interface LastCheck {
        fun get(): Long
        fun set(millis: Long)
    }

    private class PrefsLastCheck(context: Context) : LastCheck {
        private val prefs = context.getSharedPreferences("nexflow_store", Context.MODE_PRIVATE)
        override fun get(): Long = prefs.getLong(KEY, 0L)
        override fun set(millis: Long) = prefs.edit { putLong(KEY, millis) }

        private companion object {
            const val KEY = "revocation_checked_at"
        }
    }

    // A failed read does not move [lastCheck], so without this an offline phone would retry on
    // every return to the app.
    private var lastAttempt = 0L

    suspend fun checkIfDue() {
        val now = clock()
        val checked = lastCheck.get()
        // A last-check time in the future (the clock was set back) counts as never.
        if (checked in 1..now && now - checked < INTERVAL_MS) return
        if (lastAttempt in 1..now && now - lastAttempt < RETRY_MS) return
        val rows = installs.all()
        if (rows.isEmpty()) return
        lastAttempt = now

        val load = try {
            loadIndex()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        // A cached index is as signed as a fresh one, so a revocation it carries is acted on even
        // when this read failed; only a successful read counts as "checked".
        val index = load.index ?: return
        act(index.revoked, rows)
        if (load.problem == null) lastCheck.set(now)
    }

    private suspend fun act(revoked: List<StoreRevoked.Entry>, rows: List<StoreInstallEntity>) {
        for (entry in revoked) {
            val malicious = entry.reason == MALICIOUS
            val reason = if (malicious) MALICIOUS else BROKEN
            val affected = rows.filter { it.slug == entry.slug && it.revokedReason != reason }
            // A flow reported broken may later be reported malicious; the reverse changes nothing.
            if (affected.isEmpty() || (!malicious && affected.all { it.revokedReason == MALICIOUS })) continue
            for (row in affected) {
                val flow = flows.getById(row.flowId) ?: continue
                if (malicious) flows.setEnabled(row.flowId, false)
                tell(flow.name, malicious)
            }
            installs.markRevoked(entry.slug, reason)
        }
    }

    companion object {
        const val MALICIOUS = "malicious"
        const val BROKEN = "broken"
        const val INTERVAL_MS = 6 * 60 * 60 * 1000L
        const val RETRY_MS = 30 * 60 * 1000L
    }
}
