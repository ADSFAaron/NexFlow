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
package com.nexflow.ui.flows

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.service.FlowEngine
import com.nexflow.service.FlowRecorder
import com.nexflow.ui.flowimport.ImportViewModel
import com.nexflow.ui.theme.NexFlowTheme
import com.nexflow.ui.update.UpdateViewModel
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The real Flows page at the widths it changes at: one card a row, or two. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowsScreenWidthTest {
    @get:Rule
    val rule = createComposeRule()

    private fun flow(name: String) = Flow(
        id = name, schemaVersion = 2, name = name, description = "", author = null, icon = null,
        iconColor = null, tags = emptyList(), enabled = false, createdAt = 0L, updatedAt = 0L,
        triggers = emptyList(), triggerLogic = TriggerLogic.ANY, conditions = emptyList(),
        actions = emptyList(), variables = emptyList(),
    )

    @Before
    fun setUp() {
        mockkObject(FlowRecorder.Companion)
        every { FlowRecorder.from(any()) } returns mockk(relaxed = true) {
            every { state } returns MutableStateFlow(FlowRecorder.State())
        }
    }

    @After
    fun tearDown() = unmockkObject(FlowRecorder.Companion)

    private fun show() {
        val repository = mockk<FlowRepository>(relaxed = true) {
            every { observeAll() } returns flowOf(listOf(flow("Alpha"), flow("Bravo")))
        }
        val engine = mockk<FlowEngine>(relaxed = true) {
            every { runningFlows } returns MutableStateFlow(emptyList())
        }
        val vm = FlowsViewModel(
            repository,
            engine,
            mockk(relaxed = true),
            mockk(relaxed = true) { every { installedFlowIds } returns flowOf(emptySet()) },
        )
        val updates = UpdateViewModel(
            mockk(relaxed = true) {
                every { banner } returns MutableStateFlow(null)
                every { autoCheckEnabled } returns MutableStateFlow(false)
            },
        )
        val import = ImportViewModel(mockk(relaxed = true), mockk(relaxed = true))
        rule.setContent {
            NexFlowTheme(dynamicColor = false) { FlowsScreen(vm = vm, importVm = import, updateVm = updates) }
        }
    }

    private fun card(name: String): DpRect = rule.onNodeWithText(name).assertIsDisplayed().getBoundsInRoot()

    private fun assertOneColumn(width: Int) {
        val first = card("Alpha")
        val second = card("Bravo")
        assertEquals(first.left, second.left)
        assertEquals(16f, first.left.value, 1f)
        assertEquals((width - 16).toFloat(), first.right.value, 1f)
        assert(second.top > first.bottom) { "$second is not under $first" }
    }

    /** [end] is where the right card stops: 16dp short of the page's usable edge. */
    private fun assertTwoColumns(end: Int) {
        val first = card("Alpha")
        val second = card("Bravo")
        assertEquals(first.top, second.top)
        assertEquals(16f, first.left.value, 1f)
        assertEquals(8f, (second.left - first.right).value, 1f)
        assertEquals(end.toFloat(), second.right.value, 1f)
        assertEquals((first.right - first.left).value, (second.right - second.left).value, 1f)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `a phone shows one card a row`() {
        show()
        assertOneColumn(411)
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp")
    fun `an unfolded foldable shows two cards a row`() {
        show()
        assertTwoColumns(673 - 16)
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun `a phone on its side shows two cards, clear of the add button`() {
        show()
        assertTwoColumns(891 - 80 - 16)
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp")
    fun `large text keeps one card a row`() {
        RuntimeEnvironment.setFontScale(1.3f)
        show()
        assertOneColumn(673)
    }

    @Test
    @Config(qualifiers = "w673dp-h841dp")
    fun `a banner takes the whole row above the two columns`() {
        show()
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        // The switch is off in a test, so the page says so above the cards.
        val banner = rule.onNodeWithText(context.getString(com.nexflow.R.string.flows_service_off_banner))
            .getBoundsInRoot()
        assert(banner.bottom < card("Alpha").top) { "$banner is not above the cards" }
        assertTwoColumns(673 - 16)
    }
}
