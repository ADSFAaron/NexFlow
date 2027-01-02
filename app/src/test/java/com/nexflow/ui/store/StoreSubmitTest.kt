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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.store.tools.StoreValidator
import com.nexflow.R
import com.nexflow.core.flowschema.SetupField
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.store.StoreSecrets
import com.nexflow.data.toDomain
import com.nexflow.service.FlowRecorder
import com.nexflow.testing.decodeV1
import com.nexflow.ui.flows.detail.config.info
import java.util.Date
import java.util.Locale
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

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
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
    }

    @After
    fun tearDown() {
        db.close()
        Dispatchers.resetMain()
    }

    private fun saveFlow(name: String = "Home arrival"): String {
        val json = decodeV1(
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
            context,
        )
        runBlocking { vm.state.first { it.loaded } }
        return vm
    }

    /** A flow that opens one app, as the screenshot that prompted this showed: its package is what is personal. */
    private fun saveFlowOpening(packageName: String): String {
        val json = decodeV1(
            """
            {"schema_version":1,"id":"22222222-2222-4222-8222-222222222222","name":"Music","description":"",
             "tags":[],"enabled":true,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
             "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
             "actions":[{"id":"a1","type":"OPEN_APP","config":{"package_name":"$packageName"},"order":0,"enabled":true}],
             "variables":[]}
            """,
        ).getOrThrow()
        val flow = json.toDomain(forceDisabled = false)
        runBlocking { flows.save(flow) }
        return flow.id
    }

    private fun installApp(packageName: String, label: String) {
        val info = android.content.pm.ApplicationInfo().apply {
            this.packageName = packageName
            nonLocalizedLabel = label
        }
        val pkg = android.content.pm.PackageInfo().apply {
            this.packageName = packageName
            applicationInfo = info
        }
        org.robolectric.Shadows.shadowOf(context.packageManager).installPackage(pkg)
    }

    /** Decides what the author has not (as "ask the installer"), keeps what they did, and walks to the review. */
    private fun StoreSubmitViewModel.review() {
        state.value.fields.filter { !it.decided }.forEach { setAsk(it.candidate.target, true) }
        next()
        next()
    }

    @Test
    fun `the wizard offers every personal value, undecided, with tokens hidden by default`() {
        val vm = viewModel(saveFlow())

        val fields = vm.state.value.fields
        assertEquals(listOf("ssid", "headers", "number"), fields.map { it.candidate.key })
        assertTrue("nothing is decided until the author says so", fields.none { it.decided })
        assertEquals(3, vm.state.value.pending)
        assertEquals(listOf(false, true, false), fields.map { it.secret })
        assertEquals("home-arrival", vm.state.value.slug)
        assertEquals("Home arrival", vm.state.value.title)
        assertEquals("the flow's tag, in the form the store takes", "home", vm.state.value.tags)
    }

    @Test
    fun `the author cannot go on until every value is decided, one by one or all at once`() {
        val vm = viewModel(saveFlow())
        val targets = vm.state.value.fields.map { it.candidate.target }

        vm.next()
        assertEquals("nobody has looked at a single value", SubmitStep.FIELDS, vm.state.value.step)

        vm.setAsk(targets[0], true)
        vm.setAsk(targets[1], true)
        assertEquals(1, vm.state.value.pending)
        vm.next()
        assertEquals("one value is still undecided", SubmitStep.FIELDS, vm.state.value.step)

        vm.setAsk(targets[2], true)
        assertEquals(0, vm.state.value.pending)
        vm.next()
        assertEquals(SubmitStep.DETAILS, vm.state.value.step)
    }

    @Test
    fun `ask for all decides every value but changes nothing already decided`() {
        val vm = viewModel(saveFlow())
        val kept = vm.state.value.fields.first().candidate.target
        vm.setAsk(kept, false)

        vm.askForAll()

        assertEquals(0, vm.state.value.pending)
        assertEquals(listOf(false, true, true), vm.state.value.fields.map { it.askInstaller })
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
    fun `an installed app is asked for by its name, not by the key`() {
        installApp("com.example.music", "Example Music")
        val vm = viewModel(saveFlowOpening("com.example.music"))

        assertEquals("Example Music", vm.state.value.fields.single().label)
    }

    @Test
    fun `an app this phone does not have falls back to the name of the setting, and the author can still reword it`() {
        val vm = viewModel(saveFlowOpening("com.not.installed"))
        val field = vm.state.value.fields.single()
        assertEquals(fieldTitle(context, field.candidate).field, field.label)
        assertTrue("not the key it is stored under", field.label != "Package name")

        vm.setLabel(field.candidate.target, "Which music app?")
        vm.review()

        val setup = vm.state.value.built!!.submission.meta.setup
        assertEquals("Which music app?", setup.single().label.values.single())
    }

    @Test
    fun `only an app's package is named after the app`() {
        fun candidate(key: String, value: String) =
            com.nexflow.core.flowschema.StoreExport.Candidate("trigger", "t", key, value, "WIFI", secretByDefault = false)
        val known: (String) -> String? = { "Spotify" }

        assertEquals("Spotify", StoreSubmitViewModel.defaultLabelFor(candidate("package_name", "com.spotify.music"), "App", known))
        assertEquals("Network", StoreSubmitViewModel.defaultLabelFor(candidate("ssid", "Home"), "Network", known))
        assertEquals("App", StoreSubmitViewModel.defaultLabelFor(candidate("package_name", "x"), "App") { null })
        assertEquals(
            "a long app name is cut like any label",
            StoreSubmitViewModel.MAX_LABEL,
            StoreSubmitViewModel.defaultLabelFor(candidate("package_name", "x"), "App") { "A".repeat(200) }.length,
        )
    }

    @Test
    fun `a value kept in the flow stops the wizard on the first step, not at the end`() {
        val vm = viewModel(saveFlow())
        val ssid = vm.state.value.fields.first { it.candidate.key == "ssid" }.candidate.target
        vm.askForAll()
        vm.setAsk(ssid, false)

        assertEquals(1, vm.state.value.kept)
        assertFalse(vm.state.value.canContinue)
        vm.next()
        assertEquals(SubmitStep.FIELDS, vm.state.value.step)
        assertNull("nothing was built, so nothing can be copied", vm.packageText())

        vm.setAsk(ssid, true)
        assertEquals(0, vm.state.value.kept)
        vm.next()
        assertEquals(SubmitStep.DETAILS, vm.state.value.step)
    }

    @Test
    fun `a title and a valid slug are needed to go on, and Back walks the steps`() {
        val vm = viewModel(saveFlow(name = "到家"))
        assertEquals("a name with no ASCII letters has no slug to start from", "", vm.state.value.slug)

        vm.askForAll()
        vm.next()
        assertEquals(SubmitStep.DETAILS, vm.state.value.step)
        vm.next()
        assertEquals("slug missing: still on the details step", SubmitStep.DETAILS, vm.state.value.step)

        vm.setSlug("快速付款")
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
        assertEquals("a date is no name to be stuck with", "", StoreSubmitViewModel.slugFrom("錄製 2026/12/27 上午10:41"))
        assertEquals(listOf("sleep", "night-mode"), StoreNames.tags("Sleep, night mode, ,sleep").valid)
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

    private fun field(key: String, value: String, ask: Boolean = true, secret: Boolean = false, decided: Boolean = true) = SubmitField(
        com.nexflow.core.flowschema.StoreExport.Candidate("trigger", "t1", key, value, "WIFI", secretByDefault = secret),
        askInstaller = ask,
        secret = secret,
        decided = decided,
    )

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun `keeping a value warns that it would be public, and the choices report back`() {
        val changes = mutableListOf<Pair<SetupField.Target, Boolean>>()
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home"), field("number", "+1", ask = false)))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}, onAsk = { t, v -> changes += t to v }) }

        rule.onNodeWithText(text(R.string.store_submit_keep_warning)).assertExists()
        rule.onNodeWithText("Home").assertExists()
        rule.onAllNodesWithText(text(R.string.store_submit_keep))[0].performScrollTo().performClick()
        assertEquals(listOf(SetupField.Target("trigger", "t1", "ssid") to false), changes)
    }

    @Test
    fun `Next says why it stays off while a value is kept in the flow`() {
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home"), field("number", "+1", ask = false)))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_next_kept)).assertIsNotEnabled()
    }

    @Test
    fun `a value is titled with the names the editor shows, not the stored type and key`() {
        val f = field("ssid", "Home")
        val state = StoreSubmitState(loaded = true, fields = listOf(f))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(fieldTitle(context, f.candidate).toString()).assertExists()
        rule.onNodeWithText("WIFI · ssid").assertDoesNotExist()
    }

    private fun candidate(kind: String, type: String, key: String) =
        com.nexflow.core.flowschema.StoreExport.Candidate(kind, "i", key, "v", type, secretByDefault = false)

    @Test
    fun `a title is the step's and the field's name from the editor`() {
        val action = com.nexflow.core.automation.model.ActionType.OPEN_APP.info(context)

        val title = fieldTitle(context, candidate("action", "OPEN_APP", "package_name"))

        assertEquals(action.label, title.step)
        assertEquals(action.fields.first { it.key == "package_name" }.label, title.field)
        assertNotEquals("OPEN_APP", title.step)
    }

    @Test
    fun `triggers and conditions are named the same way`() {
        val trigger = com.nexflow.core.automation.model.TriggerType.WIFI.info(context)
        assertEquals(trigger.label, fieldTitle(context, candidate("trigger", "WIFI", "ssid")).step)

        val condition = com.nexflow.core.automation.model.ConditionType.entries.first { type ->
            type.info(context).fields.any { it.key == "ssid" }
        }
        assertEquals(condition.info(context).label, fieldTitle(context, candidate("condition", condition.name, "ssid")).step)
    }

    @Test
    fun `a setting the picker writes under another key is named after the picker, and told apart from it`() {
        val picker = com.nexflow.core.automation.model.ActionType.LAUNCH_SHORTCUT.info(context).fields
            .filterIsInstance<com.nexflow.ui.flows.detail.config.ConfigField.ShortcutPicker>().single()

        val own = fieldTitle(context, candidate("action", "LAUNCH_SHORTCUT", picker.key))
        val label = fieldTitle(context, candidate("action", "LAUNCH_SHORTCUT", picker.labelKey))
        val app = fieldTitle(context, candidate("action", "LAUNCH_SHORTCUT", picker.packageKey))

        assertEquals(picker.label, own.field)
        assertEquals(text(R.string.store_submit_part_name, picker.label), label.field)
        assertEquals(text(R.string.store_submit_part_app, picker.label), app.field)
        assertEquals("the three values of one picker must not share a title", 3, setOf(own, label, app).size)
    }

    @Test
    fun `a button's own ellipsis is not part of the title`() {
        val wallpaper = fieldTitle(context, candidate("action", "SET_WALLPAPER", "image"))

        assertFalse(wallpaper.field, wallpaper.field.endsWith("…"))
        assertTrue(wallpaper.field.isNotBlank())
    }

    @Test
    fun `two steps that would read the same are numbered in the order the flow lists them`() {
        val open = fieldTitle(context, candidate("action", "OPEN_APP", "package_name"))
        val sms = fieldTitle(context, candidate("action", "SEND_SMS", "number"))

        val named = titlesNumbered(context, listOf(open, sms, open))

        assertEquals(text(R.string.store_submit_repeat, open.toString(), 1), named[0])
        assertEquals("a title nothing else shares stays bare", sms.toString(), named[1])
        assertEquals(text(R.string.store_submit_repeat, open.toString(), 2), named[2])
    }

    @Test
    fun `repeated steps show their numbers on the screen`() {
        val a = field("package_name", "com.example.one")
        val b = field("package_name", "com.example.two")
        val state = StoreSubmitState(
            loaded = true,
            fields = listOf(a, b).mapIndexed { i, f -> f.copy(candidate = f.candidate.copy(kind = "action", item = "a$i", stepType = "OPEN_APP")) },
        )
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        val base = fieldTitle(context, state.fields[0].candidate).toString()

        rule.onNodeWithText(text(R.string.store_submit_repeat, base, 1)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_repeat, base, 2)).assertExists()
    }

    @Test
    fun `a step or key this build does not know falls back to what the file says`() {
        val unknownStep = fieldTitle(context, candidate("action", "FROM_THE_FUTURE", "some_key"))
        assertEquals("FROM_THE_FUTURE", unknownStep.step)
        assertEquals("Some key", unknownStep.field)

        val unknownKey = fieldTitle(context, candidate("action", "OPEN_APP", "not_a_setting"))
        assertEquals("Not a setting", unknownKey.field)
    }

    @Test
    fun `an undecided value shows no answer and no warning, and says it is waiting`() {
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home", decided = false)))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_undecided)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_keep_warning)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.store_submit_label)).assertDoesNotExist()
    }

    @Test
    fun `Next says how many values are left and stays off until they are all decided`() {
        val state = StoreSubmitState(
            loaded = true,
            fields = listOf(field("ssid", "Home"), field("number", "+1", decided = false), field("url", "u", decided = false)),
        )
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_next_pending, 2)).assertIsNotEnabled()
    }

    @Test
    fun `Next names the step it leads to once every value is decided`() {
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home")))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_next_details)).assertIsEnabled()
    }

    @Test
    fun `an empty question for the installer holds the author back and says so`() {
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home").copy(label = "")))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_next_labels)).assertIsNotEnabled()
    }

    @Test
    fun `ask for all is offered while something is undecided and reports back`() {
        var all = 0
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home", decided = false)))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}, onAskAll = { all++ }) }

        rule.onNodeWithText(text(R.string.store_submit_ask_all)).performClick()
        assertEquals(1, all)
    }

    @Test
    fun `ask for all goes away once everything is decided`() {
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home")))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_ask_all)).assertDoesNotExist()
    }

    @Test
    fun `every step is named at the top, so the author can see what follows`() {
        val state = StoreSubmitState(loaded = true, fields = listOf(field("ssid", "Home")))
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        listOf(R.string.store_submit_stage_fields, R.string.store_submit_stage_details, R.string.store_submit_stage_review)
            .forEach { rule.onNodeWithText(text(it)).assertExists() }
    }

    @Test
    fun `Next is a bar at the very bottom and the page ends above it instead of running under it`() {
        // Enough cards that the page has to scroll, which is when it used to slide under the button.
        val many = (1..8).map { field("package_name$it", "com.example.app$it") }
        val state = StoreSubmitState(loaded = true, fields = many)
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        val page = rule.onNode(hasScrollAction()).getBoundsInRoot()
        val next = rule.onNodeWithText(text(R.string.store_submit_next_details)).getBoundsInRoot()
        val root = rule.onRoot().getBoundsInRoot()

        assertTrue("the page runs under the button: it ends at ${page.bottom}, the button starts at ${next.top}", page.bottom <= next.top)
        assertTrue("the button floats ${root.bottom - next.bottom} above the bottom edge", root.bottom - next.bottom <= 24.dp)
    }

    @Test
    fun `Next on the details step says which of the slug and title is missing`() {
        val badSlug = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "bad!!", title = "T")
        rule.setContent { StoreSubmitContent(badSlug, onBack = {}, onNext = {}) }
        rule.onNodeWithText(text(R.string.store_submit_next_slug)).assertIsNotEnabled()
    }

    @Test
    fun `a flow named without ASCII letters starts with no store name, and the button says so`() {
        // The case on a real phone: a Chinese title gives no slug to start from.
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "", title = "快速付款選單")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(text(R.string.store_submit_next_slug)).assertIsNotEnabled()
    }

    @Test
    fun `what is typed as the store name and tags is what the package carries, in the store's form`() {
        val vm = viewModel(saveFlow())
        vm.setSlug("  Home Ｗｉ－Ｆｉ  ")
        vm.setTags("Home，ＷｉＦｉ、Sleep; night mode\n#bed")

        vm.review()

        val meta = vm.state.value.built!!.submission.meta
        assertEquals("home-wi-fi", meta.slug)
        assertEquals(listOf("home", "wifi", "sleep", "night-mode", "bed"), meta.tags)
        assertEquals("the form and the file are named by the same name", "home-wi-fi", vm.state.value.slugFinal)
    }

    @Test
    fun `a tag the store would refuse holds the author back on the details step, not at the end`() {
        val vm = viewModel(saveFlow())
        vm.askForAll()
        vm.next()
        vm.setTags("home, 家")

        assertFalse(vm.state.value.canContinue)
        vm.next()
        assertEquals(SubmitStep.DETAILS, vm.state.value.step)

        vm.setTags("home")
        vm.next()
        assertEquals(SubmitStep.REVIEW, vm.state.value.step)
    }

    @Test
    fun `the store name field explains itself, shows what will be used, and names what is wrong`() {
        val typed = androidx.compose.runtime.mutableStateOf("Home  WiFi")
        rule.setContent {
            StoreSubmitContent(
                StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = typed.value, title = "T"),
                onBack = {}, onNext = {}, onSlug = { typed.value = it },
            )
        }
        rule.onNodeWithText(text(R.string.store_submit_slug_hint)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_slug_preview, "home-wifi")).assertExists()

        typed.value = "快速付款"
        rule.onNodeWithText(text(R.string.store_submit_slug_chars)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_next_slug)).assertIsNotEnabled()

        typed.value = "ab"
        rule.onNodeWithText(text(R.string.store_submit_slug_short)).assertExists()
    }

    @Test
    fun `the tags field shows what will be sent, whichever comma was typed`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "ok-name", title = "T", tags = "Home，WiFi、night mode")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_tags_preview, "home, wifi, night-mode")).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_next_review)).assertIsEnabled()
    }

    @Test
    fun `a tag that cannot be one is named, and Next says to fix it`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "ok-name", title = "T", tags = "home, 家")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_tags_bad, "家")).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_next_tags)).assertIsNotEnabled()
    }

    @Test
    fun `a recording nobody has named starts with no title and no store name`() {
        val unnamed = viewModel(saveFlow(FlowRecorder.defaultName(context, Date()))).state.value
        assertEquals("", unnamed.title)
        assertEquals("", unnamed.slug)

        // Named by its author, even if it begins the same way.
        val named = FlowRecorder.defaultName(context, Date()) + " at home"
        assertEquals(named, viewModel(saveFlow(named)).state.value.title)
    }

    @Test
    fun `a store name or tags sent as typed are not repeated under the field`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "ok-name", title = "T", tags = "home, wifi")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_slug_preview, "ok-name")).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.store_submit_tags_preview, "home, wifi")).assertDoesNotExist()
    }

    @Test
    fun `the language is one tile that opens a menu of the four`() {
        val chosen = mutableListOf<String>()
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, language = "zh-TW")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}, onLanguage = { chosen += it }) }

        rule.onNodeWithText("日本語").assertDoesNotExist()
        rule.onNodeWithText("繁體中文").performScrollTo().performClick()
        rule.onNodeWithText("日本語").performClick()
        assertEquals(listOf("ja"), chosen)
        rule.onNodeWithText("日本語").assertDoesNotExist()
    }

    @Test
    fun `the review shows the title, description and store name that go public`() {
        val vm = viewModel(saveFlow())
        vm.setTitle("My title")
        vm.setDescription("What it is for")
        vm.setSlug("my-name")
        vm.review()
        val state = vm.state.value
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        listOf("My title", "What it is for", "my-name").forEach { rule.onNodeWithText(it).assertExists() }
    }

    @Test
    fun `a missing title is named before a missing slug`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "", title = " ")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(text(R.string.store_submit_next_title)).assertIsNotEnabled()
    }

    @Test
    fun `Next is enabled once the details are valid`() {
        val state = StoreSubmitState(loaded = true, step = SubmitStep.DETAILS, slug = "good-slug", title = "T")
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }
        rule.onNodeWithText(text(R.string.store_submit_next_review)).assertIsEnabled()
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
        rule.onNodeWithText(text(R.string.store_submit_copy_open)).assertIsDisplayed().performClick()
        rule.onNodeWithText(text(R.string.store_submit_save_file)).performScrollTo().performClick()
        assertEquals(1, opened)
        assertEquals(1, saved)
    }

    @Test
    fun `a failing review lists the problems and offers no way out with the package`() {
        val vm = viewModel(saveFlow())
        vm.review()
        // The wizard no longer lets a refusable value through, but the store's own check stays the last word.
        val state = vm.state.value.let { it.copy(built = it.built!!.copy(findings = listOf(StoreValidator.Finding("action[0] (SEND_SMS).number: not allowed")))) }
        rule.setContent { StoreSubmitContent(state, onBack = {}, onNext = {}) }

        rule.onNodeWithText(text(R.string.store_submit_review_problems)).assertExists()
        rule.onNodeWithText(text(R.string.store_submit_copy_open)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.store_submit_save_file)).assertDoesNotExist()
    }
}
