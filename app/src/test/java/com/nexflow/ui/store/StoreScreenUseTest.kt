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

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.TriggerJson
import com.nexflow.ui.flows.detail.config.ConfigField
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.Locale

/** What the store page says before someone installs a flow that taps around in other apps. */
@RunWith(AndroidJUnit4::class)
class StoreScreenUseTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val settings = "com.android.settings"
    private val flow = FlowSerializer.decode(File("../docs/ui-automation/examples/wifi-share.recorded.flow").readText()).getOrThrow()
        .copy(triggers = listOf(TriggerJson("t1", "MANUAL", JsonObject(emptyMap()))))
    private val meta = StoreMeta(
        "share-wifi", 1, mapOf("en" to StoreMeta.Text("Share Wi-Fi")),
        testedOn = StoreMeta.TestedOn("zh-TW", android = "16", brand = "samsung"),
    )

    private fun use(flow: FlowJson = this.flow, phone: String = "zh-TW") =
        screenUse(context, flow, meta, Locale.ENGLISH, Locale.forLanguageTag(phone))

    private fun installSettings() = shadowOf(context.packageManager).installPackage(
        PackageInfo().apply {
            packageName = settings
            applicationInfo = ApplicationInfo().apply { packageName = settings; name = "Settings"; nonLocalizedLabel = "Settings" }
        },
    )

    @Test
    fun `an app is named as this phone names it, or by package when it is not here`() {
        assertEquals(emptyList<String>() to listOf(settings), use()!!.let { it.apps to it.notFound })
        installSettings()
        assertEquals(listOf("Settings") to emptyList<String>(), use()!!.let { it.apps to it.notFound })
        assertTrue(use()!!.settings)
    }

    @Test
    fun `only a flow with a trigger of its own starts by itself`() {
        assertFalse(use()!!.startsByItself)
        val timed = flow.copy(triggers = flow.triggers + TriggerJson("t2", "TIME", JsonObject(emptyMap())))
        assertTrue(use(timed)!!.startsByItself)
    }

    @Test
    fun `the language warning is about the phone's words, not the country`() {
        assertNull(use(phone = "zh-Hant-TW")!!.otherLanguage)
        assertEquals("English (United States)" to "Chinese (Taiwan)", use(phone = "en-US")!!.otherLanguage)
        assertTrue("Simplified is other text", use(phone = "zh-Hans-CN")!!.otherLanguage != null)
    }

    @Test
    fun `a flow that does not look at the screen says nothing`() {
        assertNull(use(flow.copy(actions = emptyList())))
    }

    private val entry = StoreIndex.Entry(
        slug = "share-wifi", version = 1, author = "someone", official = false,
        languages = meta.languages, tags = emptyList(), minAppVersion = "1.7.1", flavors = listOf("github"),
        risks = listOf("UI_TAP"), setupCount = 1, bundle = "bundles/share-wifi-1.json", sha256 = "",
    )
    private val asked = SetupField("network", SetupField.Target.screenText("network"), mapOf("en" to "Wi-Fi name"), optional = true)
    private val answers = mutableMapOf<String, String>()

    private fun show(flow: FlowJson, meta: StoreMeta) = rule.setContent {
        StoreDetailContent(
            slug = entry.slug, state = StoreDetailState(loading = false, entry = entry, meta = meta, flow = flow), installedCopies = 0,
            onBack = {}, onRetry = {}, onSetupValue = { id, value -> answers[id] = value }, onInstall = {},
        )
    }

    @Test
    fun `the page warns about settings, starting by itself and the language`() {
        installSettings()
        show(flow.copy(triggers = listOf(TriggerJson("t2", "TIME", JsonObject(emptyMap())))), meta)
        listOf(
            context.getString(R.string.store_screen_apps),
            "Settings",
            context.getString(R.string.store_screen_settings),
            context.getString(R.string.store_screen_by_itself),
            context.getString(R.string.store_screen_other_language, "English (United States)", "Chinese (Taiwan)"),
        ).forEach { rule.onNodeWithText(it).performScrollTo() }
        rule.onNodeWithText("Android 16 · samsung", substring = true).performScrollTo()
    }

    @Test
    fun `someone asked for a text is told where to read it`() {
        installSettings()
        val asking = ScreenTexts.replace(flow, mapOf("HomeWiFi" to ScreenTexts.placeholder("network")))
        show(asking, meta.copy(setup = listOf(asked)))
        val where = context.getString(R.string.store_setup_screen_where, "Settings")
        rule.onNodeWithText(where).performScrollTo().performClick()
        // On the page, and again in the field it opens.
        assertTrue(rule.onAllNodesWithText(where).fetchSemanticsNodes().size >= 2)
    }

    @Test
    fun `what it does on screen is said once, in plain words`() {
        show(flow, meta)
        rule.onNodeWithText(context.getString(R.string.store_verb_tap), substring = true).performScrollTo()
        rule.onNodeWithText(context.getString(R.string.act_ui_tap_label)).assertDoesNotExist()
        rule.onNodeWithText(context.getString(R.string.store_risks_title)).assertDoesNotExist()
    }

    @Test
    fun `a text on screen is asked for in a plain field and holds the install back`() {
        val asking = ScreenTexts.replace(flow, mapOf("HomeWiFi" to ScreenTexts.placeholder("network")))
        show(asking, meta.copy(setup = listOf(asked)))

        rule.onNodeWithText(context.getString(R.string.store_install_pending, 1)).assertIsNotEnabled()
        rule.onNodeWithText(context.getString(R.string.store_setup_screen_text)).performScrollTo()
        rule.onNodeWithText("Wi-Fi name").performScrollTo().performClick()
        // On the page, and again in the field it opens.
        assertTrue(rule.onAllNodesWithText(context.getString(R.string.store_setup_screen_text)).fetchSemanticsNodes().size >= 2)

        val input = setupInput(context, asking, asked, Locale.ENGLISH, "").single() as ConfigField.TextInput
        assertEquals("network" to "Wi-Fi name", input.key to input.label)
    }
}
