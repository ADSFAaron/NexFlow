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
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.service.NexFlowAccessibilityService
import com.nexflow.trigger.TimeTriggerScheduler
import io.mockk.mockk
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A recorded flow is made of `UI_*` steps, and every one of them reads or acts on the screen
 * through the accessibility service. The checker listed only the old v1 actions, so switching the
 * service off left a recorded flow looking healthy — no badge, no wizard — until it failed.
 */
@RunWith(AndroidJUnit4::class)
class UiActionAccessibilityPermissionTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val checker = FlowPermissionChecker(context, mockk<TimeTriggerScheduler>(relaxed = true))

    private val uiTypes = ActionType.entries.filter { it.name.startsWith("UI_") }

    private fun flowWith(vararg types: ActionType, enabled: Boolean = true) = Flow(
        id = "f1",
        schemaVersion = 2,
        name = "recorded",
        description = "",
        author = null,
        tags = emptyList(),
        enabled = true,
        createdAt = 0L,
        updatedAt = 0L,
        triggers = listOf(Trigger(id = "t1", type = TriggerType.MANUAL, config = emptyMap())),
        triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = types.mapIndexed { index, type ->
            Action("a$index", type, JsonObject(emptyMap()), order = index, enabled = enabled)
        },
        variables = emptyList(),
    )

    private fun setAccessibility(on: Boolean) {
        val service = ComponentName(context, NexFlowAccessibilityService::class.java).flattenToString()
        Settings.Secure.putString(
            context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, if (on) service else "",
        )
    }

    @Test
    fun `every UI step reports the accessibility service as missing when it is off`() {
        setAccessibility(false)
        assertTrue("the UI_* action types should exist", uiTypes.isNotEmpty())
        for (type in uiTypes) {
            val missing = checker.missingPermissions(flowWith(type))
            assertEquals("$type must ask for accessibility", listOf(SpecialAccess.ACCESSIBILITY), missing.map { it.special })
        }
    }

    @Test
    fun `a whole recording asks for it once`() {
        setAccessibility(false)
        assertEquals(1, checker.missingPermissions(flowWith(*uiTypes.toTypedArray())).size)
    }

    @Test
    fun `nothing is reported while the service is on`() {
        setAccessibility(true)
        for (type in uiTypes) {
            assertTrue("$type", checker.missingPermissions(flowWith(type)).isEmpty())
        }
    }

    @Test
    fun `a disabled step does not need it`() {
        setAccessibility(false)
        assertTrue(checker.missingPermissions(flowWith(ActionType.UI_TAP, enabled = false)).isEmpty())
    }
}
