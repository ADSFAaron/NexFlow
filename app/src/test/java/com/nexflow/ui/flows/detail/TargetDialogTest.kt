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
package com.nexflow.ui.flows.detail

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The ways a step finds its element, as the editor lists them. Each row is one toggle — tapping
 * its description switches it, so it is also what a screen reader announces — and Save stores
 * only the ways left on. Found on a phone: a bare checkbox had no label of its own.
 */
@RunWith(AndroidJUnit4::class)
class TargetDialogTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = Locator.Node("s", text = TextMatch(TextMatchMode.EXACT, "HomeWifi"))
    private val status = Locator.Node("s", text = TextMatch(TextMatchMode.STARTS_WITH, "Connected"))
    private val saved = mutableListOf<TargetSpec>()

    private fun show() = rule.setContent {
        TargetDialog(
            actionId = "a",
            title = "t",
            target = TargetSpec(name, listOf(status)),
            allowedPackages = emptyList(),
            pending = false,
            onSave = { saved += it; true },
            onDismiss = {},
            onDelete = {},
        )
    }

    private fun row(index: Int, locator: Locator) =
        rule.onNodeWithText("$index. ${TargetText.locator(context, locator)}")

    @Test
    fun `tapping a way's description switches it off and Save keeps the rest`() {
        show()
        val save = rule.onNodeWithText(context.getString(R.string.action_save))
        save.assertIsNotEnabled()

        row(1, name).assertIsOn().performClick()
        row(1, name).assertIsOff()
        save.assertIsEnabled().performClick()
        rule.waitForIdle()

        assertEquals(listOf(TargetSpec(status)), saved)
    }

    @Test
    fun `the last way left on stays on`() {
        show()
        row(1, name).performClick()
        row(2, status).performClick()

        row(2, status).assertIsOn()
        rule.onNodeWithText(context.getString(R.string.fd_target_need_one)).assertExists()
    }
}
