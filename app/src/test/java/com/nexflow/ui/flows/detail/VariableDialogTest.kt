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
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** What the variable dialog refuses, because saving it would lose data or be thrown away. */
@RunWith(AndroidJUnit4::class)
class VariableDialogTest {

    @get:Rule
    val compose = createComposeRule()

    private var saved: Variable? = null

    private fun show(variable: Variable, existingNames: List<String> = listOf(variable.name)) = compose.setContent {
        VariableDialog(variable = variable, existingNames = existingNames, onConfirm = { saved = it }, onDismiss = {})
    }

    private fun save() = compose.onNodeWithText("Save")

    @Test
    fun `a variable cannot be renamed onto another one`() {
        show(Variable("a", VariableType.STRING, "1"), listOf("a", "b"))

        compose.onNodeWithText("a").performTextReplacement("b")

        save().assertIsNotEnabled()
        compose.onNodeWithText("A variable with this name already exists").assertExists()
    }

    @Test
    fun `a name that no reference could spell is refused`() {
        show(Variable("a", VariableType.STRING, "1"))

        var typed = "a"
        listOf("x}", "{x", "g:x", "trigger.x").forEach { name ->
            compose.onNodeWithText(typed).performTextReplacement(name)
            typed = name
            save().assertIsNotEnabled()
        }
        compose.onNodeWithText(typed).performTextReplacement("home town")
        save().assertIsEnabled()
    }

    @Test
    fun `a number variable only saves a number`() {
        show(Variable("count", VariableType.INTEGER, "3"))

        compose.onNodeWithText("3").performTextReplacement("three")
        save().assertIsNotEnabled()

        compose.onNodeWithText("three").performTextReplacement(" 4 ")
        save().assertIsEnabled().performClick()

        assertEquals("4", saved?.defaultValue)
    }
}
