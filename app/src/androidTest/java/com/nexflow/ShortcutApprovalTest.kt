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
package com.nexflow

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.shortcut.ShortcutApproval
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ShortcutApprovalTest {
    @Test
    fun proofOnlyAuthorizesItsInstallationAndFlow() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val first = "shortcut-test-${UUID.randomUUID()}"
        val other = "shortcut-test-${UUID.randomUUID()}"
        fun installation(prefs: String): Context = object : ContextWrapper(app) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences =
                app.getSharedPreferences(prefs, mode)
        }
        try {
            val original = installation(first)
            val proof = ShortcutApproval.sign(original, "flow-a")
            assertTrue(ShortcutApproval.allows(original, "flow-a", proof))
            assertTrue(ShortcutApproval.allows(installation(first), "flow-a", proof))
            assertFalse(ShortcutApproval.allows(original, "flow-b", proof))
            assertFalse(ShortcutApproval.allows(original, "flow-a", null))
            assertFalse(ShortcutApproval.allows(installation(other), "flow-a", proof))
        } finally {
            app.deleteSharedPreferences(first)
            app.deleteSharedPreferences(other)
        }
    }
}
