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
package com.nexflow.share

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerType
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Whether [this] flow is one a shared item can be handed to. */
val Flow.acceptsShare: Boolean get() = triggers.any { it.type == TriggerType.SHARE }

/**
 * Puts NexFlow in the system share sheet only while an enabled flow can take what is shared, by
 * enabling the `activity-alias` that carries the SEND filter — the same technique as
 * [com.nexflow.nfc.NfcBackgroundDispatch].
 *
 * It follows the flows rather than the engine: sharing is something the user does by hand, so it
 * works with automation switched off, like a manual run.
 */
@Singleton
class ShareDispatch @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val alias = ComponentName(context, ALIAS_CLASS)

    fun sync(flows: List<Flow>) {
        val target = if (flows.any { it.enabled && it.acceptsShare }) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        try {
            // Read first: writing package state is a cross-process call, and this runs on every change.
            if (context.packageManager.getComponentEnabledSetting(alias) == target) return
            context.packageManager.setComponentEnabledSetting(alias, target, PackageManager.DONT_KILL_APP)
        } catch (e: IllegalArgumentException) {
            Log.e("ShareDispatch", "Share alias $ALIAS_CLASS is not declared in the manifest", e)
        }
    }

    companion object {
        /** Must match the `android:name` of the activity-alias in AndroidManifest.xml. */
        const val ALIAS_CLASS = "com.nexflow.share.ShareTargetAlias"
    }
}
