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
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EnabledServicesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val pkg = context.packageName
    private val accessibility = "$pkg/com.nexflow.service.NexFlowAccessibilityService"
    private val listener = "$pkg/com.nexflow.service.NexFlowNotificationListenerService"

    private fun component(flat: String) = ComponentName.unflattenFromString(flat)!!

    private fun setAccessibility(value: String?) =
        Settings.Secure.putString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, value)

    private fun setListeners(value: String?) =
        Settings.Secure.putString(context.contentResolver, "enabled_notification_listeners", value)

    @Test
    fun `a listed component is found among others`() {
        val list = "other.app/.Service:$accessibility:app.lawnchair/.LawnchairAccessibilityService"
        assertTrue(EnabledServices.contains(list, component(accessibility)))
    }

    @Test
    fun `nothing listed means not enabled`() {
        assertFalse(EnabledServices.contains(null, component(accessibility)))
        assertFalse(EnabledServices.contains("", component(accessibility)))
    }

    // The bug: `contains(packageName)` is true for any package that merely starts with ours.
    @Test
    fun `a sibling package that starts with ours does not count`() {
        val sibling = "$pkg.uitest/com.nexflow.service.NexFlowAccessibilityService"
        assertFalse(EnabledServices.contains(sibling, component(accessibility)))
        assertFalse(EnabledServices.contains("app.lawnchair/.X:$sibling", component(accessibility)))
    }

    @Test
    fun `another service of ours is not this one`() {
        assertFalse(EnabledServices.contains(listener, component(accessibility)))
    }

    @Test
    fun `the short form the system sometimes writes is accepted`() {
        assertTrue(EnabledServices.contains("$pkg/.service.NexFlowAccessibilityService", component("$pkg/$pkg.service.NexFlowAccessibilityService")))
    }

    @Test
    fun `malformed entries are skipped, not fatal`() {
        assertTrue(EnabledServices.contains("garbage::/:$accessibility", component(accessibility)))
        assertFalse(EnabledServices.contains("garbage::/", component(accessibility)))
    }

    @Test
    fun `accessibility reads the live setting`() {
        setAccessibility(null)
        assertFalse(EnabledServices.accessibilityEnabled(context))
        setAccessibility(accessibility)
        assertTrue(EnabledServices.accessibilityEnabled(context))
        // Ours switched off while a side-by-side build stays on: must read as off.
        setAccessibility("$pkg.uitest/com.nexflow.service.NexFlowAccessibilityService")
        assertFalse(EnabledServices.accessibilityEnabled(context))
    }

    @Test
    fun `notification listener reads the live setting`() {
        setListeners(null)
        assertFalse(EnabledServices.notificationListenerEnabled(context))
        setListeners(listener)
        assertTrue(EnabledServices.notificationListenerEnabled(context))
        setListeners("$pkg.uitest/com.nexflow.service.NexFlowNotificationListenerService")
        assertFalse(EnabledServices.notificationListenerEnabled(context))
    }
}
