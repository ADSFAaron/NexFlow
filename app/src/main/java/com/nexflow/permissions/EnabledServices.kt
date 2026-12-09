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
package com.nexflow.permissions

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import com.nexflow.service.NexFlowAccessibilityService
import com.nexflow.service.NexFlowNotificationListenerService

/**
 * Whether NexFlow's own accessibility service and notification listener are switched on.
 *
 * Both lists are colon-separated flattened component names. Matching the package name as a
 * substring is wrong: `com.adsf.nexflow.uitest/…` contains `com.adsf.nexflow`, so another app
 * whose package starts with ours (a side-by-side debug build, say) made the row read "granted"
 * after the user had switched ours off. Entries are therefore parsed and compared as components.
 */
internal object EnabledServices {

    private const val NOTIFICATION_LISTENERS = "enabled_notification_listeners"

    fun accessibilityEnabled(context: Context): Boolean = contains(
        Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES),
        ComponentName(context, NexFlowAccessibilityService::class.java),
    )

    fun notificationListenerEnabled(context: Context): Boolean = contains(
        Settings.Secure.getString(context.contentResolver, NOTIFICATION_LISTENERS),
        ComponentName(context, NexFlowNotificationListenerService::class.java),
    )

    /**
     * @param flattened the raw setting value; entries that are not valid component names are
     * skipped. The short form (`pkg/.Name`) is accepted: [ComponentName.unflattenFromString]
     * resolves it against the package.
     */
    fun contains(flattened: String?, component: ComponentName): Boolean =
        !flattened.isNullOrEmpty() && flattened.split(':').any {
            ComponentName.unflattenFromString(it) == component
        }
}
