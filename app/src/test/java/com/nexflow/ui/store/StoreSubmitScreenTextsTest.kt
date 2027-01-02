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
package com.nexflow.ui.store

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.BuildConfig
import com.nexflow.R
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreExport.ScreenText
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.store.StoreSecrets
import com.nexflow.data.toDomain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Submitting a recorded flow. A recording holds whatever was on the author's screen, so what matters
 * is that no text gets out without them having said so.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class StoreSubmitScreenTextsTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: NexFlowDatabase
    private lateinit var flows: FlowRepositoryImpl

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private val wifiShare: FlowJson =
        FlowSerializer.decode(File("../docs/ui-automation/examples/wifi-share.recorded.flow").readText()).getOrThrow()

    private fun viewModel(flow: FlowJson = wifiShare): StoreSubmitViewModel {
        // Only the GitHub build can hold such a flow at all.
        assumeTrue(BuildConfig.FLAVOR == "github")
        val domain = flow.toDomain(forceDisabled = false)
        runBlocking { flows.save(domain) }
        val vm = StoreSubmitViewModel(
            SavedStateHandle(mapOf(StoreSubmitViewModel.ARG_FLOW_ID to domain.id)),
            flows, GlobalVariableRepositoryImpl(db.globalVariableDao()), StoreSecrets(db.storeInstallDao()), context,
        )
        runBlocking { vm.state.first { it.loaded } }
        return vm
    }

    private fun StoreSubmitViewModel.text(value: String) = state.value.texts.first { it.text.value == value }
    private fun StoreSubmitViewModel.toReview() {
        setSlug("share-wifi")
        setTitle("Share Wi-Fi")
        next()
        next()
    }

    @Test
    fun `leaving the network's name out gives a package that passes without it and asks nothing`() {
        val vm = viewModel()
        assertEquals("nothing is decided for the author", vm.state.value.texts.size, vm.state.value.texts.count { it.choice == null })

        vm.setTextChoice("HomeWiFi", ScreenText.REMOVE)
        vm.publishRest()
        vm.toReview()

        val built = vm.state.value.built!!
        assertEquals(emptyList<String>(), built.problems)
        assertEquals(emptyList<Any>(), built.submission.meta.setup)
        val text = vm.packageText()!!
        assertFalse("HomeWiFi" in text)
        assertTrue("已連線" in text)
        assertEquals(listOf("UI_TAP"), built.risks)
    }

    @Test
    fun `making the rest public leaves out what looks like the author's own`() {
        val vm = viewModel()

        vm.publishRest()

        assertNull(vm.text("HomeWiFi").choice)
        assertEquals(1, vm.state.value.pending)
        assertFalse(vm.state.value.canContinue)
        vm.next()
        assertEquals(SubmitStep.FIELDS, vm.state.value.step)
    }

    @Test
    fun `making the rest public does not undo an answer`() {
        val vm = viewModel()
        vm.setTextChoice("分享", ScreenText.ASK)
        vm.publishRest()
        assertEquals(ScreenText.ASK, vm.text("分享").choice)
    }

    @Test
    fun `a text asked of the installer needs a question, and goes out as one`() {
        val vm = viewModel()
        vm.publishRest()
        vm.setTextChoice("HomeWiFi", ScreenText.ASK)
        // Nothing is suggested: a stock wording would be published by whoever skips over it.
        assertEquals("", vm.text("HomeWiFi").label)
        assertFalse(vm.state.value.canContinue)
        vm.setTextLabel("HomeWiFi", " ")
        assertFalse(vm.state.value.canContinue)

        vm.setTextLabel("HomeWiFi", "Name of the Wi-Fi")
        vm.setTextSecret("HomeWiFi", true)
        vm.toReview()

        val built = vm.state.value.built!!
        assertEquals(emptyList<String>(), built.problems)
        val setup = built.submission.meta.setup.single()
        assertEquals("Name of the Wi-Fi" to true, setup.label.values.single() to setup.secret)
        assertFalse("HomeWiFi" in vm.packageText()!!)
    }

    @Test
    fun `two texts that stand in for each other cannot both be left out`() {
        val vm = viewModel()
        vm.setTextChoice("HomeWiFi", ScreenText.REMOVE)
        assertFalse("it is all that is left to find the row by", vm.text("已連線").canRemove)

        vm.setTextChoice("已連線", ScreenText.REMOVE)
        assertNull("not offered, so not taken either", vm.text("已連線").choice)

        vm.setTextChoice("HomeWiFi", ScreenText.PUBLIC)
        assertTrue(vm.text("已連線").canRemove)
    }

    @Test
    fun `the author's phone is named, and all but its language can be left out`() {
        val vm = viewModel()
        assertEquals("en", vm.state.value.testedOn!!.language)
        assertTrue(vm.state.value.testedOn!!.brand != null)

        vm.setShareDevice(false)
        vm.setTextChoice("HomeWiFi", ScreenText.REMOVE)
        vm.publishRest()
        vm.toReview()

        assertEquals(StoreMeta.TestedOn("en"), vm.state.value.built!!.submission.meta.testedOn)
    }

    @Test
    fun `a step still waiting for its target is said before anything is asked`() {
        val unbound = wifiShare.copy(
            actions = wifiShare.actions.mapIndexed { i, a ->
                if (a.type == "UI_TAP" && i == wifiShare.actions.indexOfFirst { it.type == "UI_TAP" }) {
                    a.copy(origin = ActionOrigin(bindingStatus = BindingStatus.NEEDS_BINDING))
                } else a
            },
        )
        val vm = viewModel(unbound)
        assertTrue(vm.state.value.blockers.toString(), vm.state.value.blockers.any { "choose what it acts on" in it.text })
        vm.state.value.texts.forEach { vm.setTextChoice(it.text.value, ScreenText.PUBLIC) }
        assertEquals(0, vm.state.value.pending)
        assertFalse("answering everything does not make the store take it", vm.state.value.canContinue)

        val state = vm.state.value
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(context.getString(R.string.store_submit_next_blocked)).assertIsNotEnabled()
        rule.onNodeWithText(context.getString(R.string.store_submit_texts_title)).assertDoesNotExist()
    }

    @Test
    fun `a recorded flow with nothing wrong is not blocked`() {
        assertEquals(emptyList<String>(), viewModel().state.value.blockers.map { it.text })
    }

    // --- the screens ---

    private fun item(value: String, instead: String? = null, choice: ScreenText? = null) =
        SubmitText(ScreenTexts.Text(value, listOf(ScreenTexts.Use("a", "UI_TAP", "/config", value, ScreenTexts.Role.LOCATOR)), instead != null, instead), choice)

    private fun str(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun `a name of the author's own is marked and offers the row's state, a label does not`() {
        val chosen = mutableListOf<Pair<String, ScreenText>>()
        val state = StoreSubmitState(loaded = true, texts = listOf(item("Home", instead = "Connected"), item("Share")))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}, onTextChoice = { t, c -> chosen += t to c }) }

        rule.onAllNodesWithText(str(R.string.store_submit_text_personal)).assertCountEquals(1)
        rule.onNodeWithText(str(R.string.store_submit_text_remove_for, "Connected")).performScrollTo().performClick()
        assertEquals(listOf("Home" to ScreenText.REMOVE), chosen)
        rule.onNodeWithText(str(R.string.store_submit_text_remove)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.store_submit_next_pending, 2)).assertIsNotEnabled()
        // It is about config values only: with none, saying there is nothing personal would be wrong here.
        rule.onNodeWithText(str(R.string.store_submit_fields_none)).assertDoesNotExist()
    }

    @Test
    fun `making the rest public is offered only while there is a rest`() {
        val state = StoreSubmitState(loaded = true, texts = listOf(item("Home", instead = "Connected"), item("Share", choice = ScreenText.PUBLIC)))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(str(R.string.store_submit_texts_rest)).assertDoesNotExist()
    }

    @Test
    fun `each step opens at its top, however far down the one before was left`() {
        var state by mutableStateOf(StoreSubmitState(loaded = true, texts = List(12) { item("Text $it", choice = ScreenText.PUBLIC) }))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText("Text 11").performScrollTo()

        state = state.copy(step = SubmitStep.DETAILS)

        rule.onNodeWithText(str(R.string.store_submit_stage_fields)).assertIsDisplayed()
    }

    @Test
    fun `the title is large again on the next step, even if this one left it collapsed`() {
        var state by mutableStateOf(StoreSubmitState(loaded = true, texts = List(12) { item("Text $it", choice = ScreenText.PUBLIC) }))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        fun top() = rule.onNodeWithText(str(R.string.store_submit_stage_fields)).getBoundsInRoot().top
        val open = top()
        rule.onNode(hasScrollAction()).performTouchInput { swipeUp() }

        state = state.copy(step = SubmitStep.DETAILS)

        rule.waitForIdle()
        assertEquals(open, top())
    }

    @Test
    fun `an address of a recorded flow may stay, with a word about it`() {
        val url = SubmitField(
            StoreExport.Candidate("action", "a", "url", "https://example.com/", "OPEN_URL", secretByDefault = false, mayStay = true),
            askInstaller = false, decided = true,
        )
        rule.setContent { StoreSubmitContent(StoreSubmitState(loaded = true, fields = listOf(url)), onBack = {}, onNext = {}) }

        rule.onNodeWithText(str(R.string.store_submit_keep_look)).performScrollTo()
        rule.onNodeWithText(str(R.string.store_submit_keep_warning)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.store_submit_next_details)).assertIsEnabled()
    }

    @Test
    fun `the review lists the texts that will be public and says to try it again`() {
        val vm = viewModel()
        vm.setTextChoice("HomeWiFi", ScreenText.REMOVE)
        vm.publishRest()
        vm.toReview()
        val state = vm.state.value
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText("網路和網際網路, 網際網路, 已連線, 分享").performScrollTo()
        rule.onNodeWithText(str(R.string.store_submit_try_again)).performScrollTo()
        rule.onNodeWithText(str(R.string.store_verb_tap)).performScrollTo()
        rule.onNodeWithText("Tap target").assertDoesNotExist()
        rule.onNodeWithText("HomeWiFi", substring = true).assertDoesNotExist()
    }
}
