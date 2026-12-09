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
import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.SetupField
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * The submission wizard: what it offers from a real saved flow, that nothing of the author's can
 * reach the text it hands over, and that each step says what it should.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class StoreSubmitTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: NexFlowDatabase
    private lateinit var flows: FlowRepositoryImpl

    private val privateValues = listOf("Aaron-Home-5G", "sk-live-123456", "+886912345678")

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val app = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(app, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), FlowSerializer.CURRENT_SCHEMA_VERSION, false)
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun saveFlow(name: String = "Home arrival"): String {
        val json = FlowSerializer.decode(
            """
            {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"$name","description":"Tell me I am home",
             "tags":["Home"],"enabled":true,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
             "triggers":[{"id":"t1","type":"WIFI","config":{"event":"CONNECTED","ssid":"Aaron-Home-5G"}}],
             "trigger_logic":"ANY","conditions":[],
             "actions":[
               {"id":"a1","type":"HTTP_REQUEST","config":{"url":"https://api.example.com/arrived","method":"POST","headers":"Authorization: Bearer sk-live-123456"},"order":0,"enabled":true},
               {"id":"a2","type":"SEND_SMS","config":{"number":"+886912345678","message":"home"},"order":1,"enabled":true}],
             "variables":[]}
            """,
        ).getOrThrow()
        val flow = json.toDomain(forceDisabled = false)
        runBlocking { flows.save(flow) }
        return flow.id
    }

    private fun viewModel(flowId: String): StoreSubmitViewModel {
        val vm = StoreSubmitViewModel(
            SavedStateHandle(mapOf(StoreSubmitViewModel.ARG_FLOW_ID to flowId)),
            flows,
            GlobalVariableRepositoryImpl(db.globalVariableDao()),
            StoreSecrets(db.storeInstallDao()),
        )
        runBlocking { vm.state.first { it.loaded } }
        return vm
    }

    private fun StoreSubmitViewModel.review() {
        next()
        next()
    }

    @Test
    fun `the wizard offers every personal value, switched on, with tokens hidden by default`() {
        val vm = viewModel(saveFlow())

        val fields = vm.state.value.fields
        assertEquals(listOf("ssid", "headers", "number"), fields.map { it.candidate.key })
        assertTrue(fields.all { it.askInstaller })
        assertEquals(listOf(false, true, false), fields.map { it.secret })
        assertEquals("home-arrival", vm.state.value.slug)
        assertEquals("Home arrival", vm.state.value.title)
        assertEquals("Home", vm.state.value.tags)
    }

    @Test
    fun `the finished package passes the check and holds none of the author's values`() {
        val vm = viewModel(saveFlow())

        vm.review()

        assertEquals(SubmitStep.REVIEW, vm.state.value.step)
        val built = vm.state.value.built
        assertNotNull(built)
        assertEquals(emptyList<String>(), built!!.problems)
        val text = vm.packageText()!!
        privateValues.forEach { assertFalse("\"$it\" must not be in the package", it in text) }
        assertEquals(listOf("SEND_SMS", "HTTP_REQUEST").sorted(), built.risks)
    }

    @Test
    fun `a label the author wrote reaches the package`() {
        val vm = viewModel(saveFlow())
        vm.setLabel(vm.state.value.fields.first { it.candidate.key == "ssid" }.candidate.target, "Your home Wi-Fi name")

        vm.review()

        val setup = vm.state.value.built!!.submission.meta.setup
        assertEquals("Your home Wi-Fi name", setup.first { it.id == "ssid" }.label.values.single())
    }

    @Test
    fun `leaving a personal value in the flow stops the package from being produced`() {
        val vm = viewModel(saveFlow())
        vm.setAsk(vm.state.value.fields.first { it.candidate.key == "ssid" }.candidate.target, false)

        vm.review()

        assertFalse(vm.state.value.built!!.ok)
        assertNull("a refused submission must not be copyable", vm.packageText())
    }

    @Test
    fun `a title and a valid slug are needed to go on, and Back walks the steps`() {
        val vm = viewModel(saveFlow(name = "到家"))
        assertEquals("a name with no ASCII letters has no slug to start from", "", vm.state.value.slug)

        vm.next()
        assertEquals(SubmitStep.DETAILS, vm.state.value.step)
        vm.next()
        assertEquals("slug missing: still on the details step", SubmitStep.DETAILS, vm.state.value.step)

        vm.setSlug("Not Valid")
        assertFalse(vm.state.value.canContinue)
        vm.setSlug("home-arrival")
        vm.setTitle(" ")
        assertFalse(vm.state.value.canContinue)
        vm.setTitle("Home arrival")
        vm.next()
        assertEquals(SubmitStep.REVIEW, vm.state.value.step)

        assertTrue(vm.back())
        assertEquals(SubmitStep.DETAILS, vm.state.value.step)
        assertNull("going back drops the old check", vm.state.value.built)
        assertTrue(vm.back())
        assertFalse("nothing before the first step", vm.back())
    }

    @Test
    fun `starting values come from the flow and the phone's language`() {
        assertEquals("home-wi-fi-ringer", StoreSubmitViewModel.slugFrom("  Home Wi-Fi ringer! "))
        assertEquals("", StoreSubmitViewModel.slugFrom("到家"))
        assertEquals(listOf("sleep", "night-mode"), StoreSubmitViewModel.parseTags("Sleep, night mode, ,sleep"))
        assertEquals("zh-TW", StoreSubmitViewModel.languageFor(Locale.forLanguageTag("zh-TW")))
        assertEquals("zh-CN", StoreSubmitViewModel.languageFor(Locale.forLanguageTag("zh-CN")))
        assertEquals("ja", StoreSubmitViewModel.languageFor(Locale.JAPAN))
        assertEquals("en", StoreSubmitViewModel.languageFor(Locale.FRANCE))
    }

    @Test
    fun `the store form opens with the slug and language filled in`() {
        val intent = submitIntent("home-arrival", "zh-TW")

        assertEquals(Intent.ACTION_VIEW, intent.action)
        val uri = intent.data!!
        assertEquals("https", uri.scheme)
        assertEquals("/ADSFAaron/nexflow-flow-store/issues/new", uri.path)
        assertEquals("submit-flow.yml", uri.getQueryParameter("template"))
        assertEquals("home-arrival", uri.getQueryParameter("slug"))
        assertEquals("zh-TW", uri.getQueryParameter("language"))
    }

    // --- the screens ---

    private fun field(key: String, value: String, ask: Boolean = true, secret: Boolean = false) = SubmitField(
        com.nexflow.core.flowschema.StoreExport.Candidate("trigger", "t1", key, value, "WIFI", secretByDefault = secret),
        askInstaller = ask,
        secret = secret,
    )

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun `switching a value off warns that it would be public, and the toggles report back`() {
        val changes = mutableListOf<Pair<SetupField.Target, Boolean>>()
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home"), field("number", "+1", ask = false)))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}, onAsk = { t, v -> changes += t to v }) }

        rule.onNodeWithText(text(R.string.store_submit_keep_warning)).assertExists()
        rule.onNodeWithText("Home").assertExists()
        rule.onAllNodes(isToggleable())[0].performClick()
        assertEquals(listOf(SetupField.Target("trigger", "t1", "ssid") to false), changes)
    }

    @Test
    fun `Next on the details step follows the slug and title`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "bad slug", title = "T")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(text(R.string.store_submit_next)).assertIsNotEnabled()
    }

    @Test
    fun `Next is enabled once the details are valid`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "good-slug", title = "T")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(text(R.string.store_submit_next)).assertIsEnabled()
    }

    @Test
    fun `a passing review offers the form and the file, a failing one only says why`() {
        val vm = viewModel(saveFlow())
        vm.review()
        var opened = 0
        var saved = 0
        val state = vm.state.value
        rule.setContent {
            StoreSubmitContent(state, onBack = {}, onNext = {}, onCopyAndOpen = { opened++ }, onSaveFile = { saved++ })
        }
        rule.onNodeWithText(text(R.string.store_submit_review_ok)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_copy_open)).performClick()
        rule.onNodeWithText(text(R.string.store_submit_save_file)).performClick()
        assertEquals(1, opened)
        assertEquals(1, saved)
    }

    @Test
    fun `a failing review lists the problems and offers no way out with the package`() {
        val vm = viewModel(saveFlow())
        vm.setAsk(vm.state.value.fields.first { it.candidate.key == "ssid" }.candidate.target, false)
        vm.review()
        val state = vm.state.value
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_review_problems)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_copy_open)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.store_submit_save_file)).assertDoesNotExist()
    }
}
