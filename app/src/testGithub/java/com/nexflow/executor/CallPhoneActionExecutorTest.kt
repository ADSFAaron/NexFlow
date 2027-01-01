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
package com.nexflow.executor

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

@RunWith(AndroidJUnit4::class)
class CallPhoneActionExecutorTest {

    private val context = ApplicationProvider.getApplicationContext<Application>()

    private suspend fun call(number: String) = CallPhoneActionExecutor(context).execute(
        Action("a", ActionType.CALL_PHONE, mapOf("number" to number), 0, true),
        mutableMapOf(),
    )

    @Test
    fun `text with no digit in it is not a call`() = runTest {
        // The last is what an undefined variable leaves behind; the dialer would reject it.
        for (number in listOf("abc", "+-", "{{nope}}")) {
            assertEquals(number, ActionResult.Failure(LogText.of("call_no_number")), call(number))
        }
        assertNull(shadowOf(context).nextStartedActivity)
    }

    @Test
    fun `a number or a service code is dialled`() = runTest {
        for (number in listOf("0912 345 678", "*#06#")) {
            assertEquals(number, ActionResult.Success, call(number))
        }
    }
}
