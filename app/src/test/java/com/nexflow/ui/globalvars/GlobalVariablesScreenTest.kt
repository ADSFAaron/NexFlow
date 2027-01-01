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
package com.nexflow.ui.globalvars

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.repository.GlobalVariableRepository
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GlobalVariablesScreenTest {
    @get:Rule
    val rule = createComposeRule()

    private val count = GlobalVariable("count", VariableType.INTEGER, defaultValue = "0", currentValue = "7")
    private val repository = FakeGlobals(count)

    @Before
    fun setUp() {
        val vm = GlobalVariablesViewModel(repository, mockk(relaxed = true))
        rule.setContent { GlobalVariablesScreen(onBack = {}, vm = vm) }
    }

    @Test
    fun `a deleted variable comes back with its value on undo`() {
        rule.onNodeWithContentDescription("Delete").performClick()
        rule.waitForIdle()
        assertEquals(emptyList<GlobalVariable>(), repository.all.value)

        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()

        assertEquals(listOf(count), repository.all.value)
    }

    @Test
    fun `undo leaves a variable made under the same name alone`() {
        rule.onNodeWithContentDescription("Delete").performClick()
        rule.waitForIdle()
        val newer = count.copy(currentValue = "1")
        repository.all.value = listOf(newer)

        rule.onNodeWithText("Undo").performClick()
        rule.waitForIdle()

        assertEquals(listOf(newer), repository.all.value)
    }

    @Test
    fun `the add button has a name for TalkBack`() {
        rule.onNodeWithContentDescription("Add variable").performClick()
        rule.onNodeWithText("New global variable").assertIsDisplayed()
    }

    @Test
    fun `the type is named and a value that does not suit it cannot be saved`() {
        rule.onNodeWithText("{{g:count}}").performClick()
        rule.onNodeWithText("Whole number").assertIsDisplayed()

        rule.onNodeWithText("0").performTextReplacement("none")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithText("Enter a whole number").assertIsDisplayed()

        rule.onNodeWithText("none").performTextReplacement(" 5 ")
        rule.onNodeWithText("Save").performClick()
        rule.waitForIdle()

        assertEquals("5", repository.all.value.single().defaultValue)
    }

    private class FakeGlobals(vararg initial: GlobalVariable) : GlobalVariableRepository {
        val all = MutableStateFlow(initial.toList())

        override fun observeAll() = all
        override suspend fun currentValues() = all.value.associate { it.name to it.currentValue }
        override suspend fun save(variable: GlobalVariable, originalName: String?) =
            all.update { list -> list.filterNot { it.name == variable.name || it.name == originalName } + variable }
        override suspend fun updateValue(name: String, value: String) =
            all.update { list -> list.map { if (it.name == name) it.copy(currentValue = value) else it } }
        override suspend fun delete(name: String) = all.update { list -> list.filterNot { it.name == name } }
    }
}
