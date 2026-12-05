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

import android.content.Intent
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.store.StoreCompatibility
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The install button follows the setup form, secrets stay masked, and the flow's state is said plainly. */
@RunWith(AndroidJUnit4::class)
class StoreDetailContentTest {
    @get:Rule
    val rule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var installs = 0

    private val entry = StoreIndex.Entry(
        slug = "telegram-notify", version = 3, author = "someone", official = false,
        languages = mapOf("en" to StoreMeta.Text("Telegram notify", "Sends a message")),
        tags = emptyList(), minAppVersion = "1.7.1", flavors = listOf("github", "play"),
        risks = listOf("HTTP_REQUEST"), setupCount = 1, bundle = "bundles/telegram-notify-3.json", sha256 = "",
    )

    private val meta = StoreJson.json.decodeFromString(
        StoreMeta.serializer(),
        """
        {"slug":"telegram-notify","version":3,"languages":{"en":{"title":"Telegram notify"}},
         "setup":[{"id":"token","target":{"kind":"action","item":"a1","key":"body"},"label":{"en":"Bot token"},"secret":true}]}
        """,
    )

    private val flow = FlowSerializer.decode(
        """
        {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"",
         "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
         "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
         "actions":[{"id":"a1","type":"HTTP_REQUEST","config":{"url":"https://api.telegram.org/x","method":"POST","body":""},"order":0,"enabled":true}],
         "variables":[]}
        """,
    ).getOrThrow()

    private fun show(state: StoreDetailState, copies: Int = 0) = rule.setContent {
        StoreDetailContent(
            slug = entry.slug, state = state, installedCopies = copies,
            onBack = {}, onRetry = {}, onSetupValue = { _, _ -> }, onInstall = { installs++ },
        )
    }

    private fun loaded(values: Map<String, String> = emptyMap(), compatibility: StoreCompatibility = StoreCompatibility.OK) =
        StoreDetailState(loading = false, entry = entry, compatibility = compatibility, meta = meta, flow = flow, setupValues = values)

    private fun text(id: Int, vararg args: Any) = context.getString(id, *args)

    @Test
    fun `install stays off until every setup field is filled`() {
        show(loaded())
        rule.onNodeWithText(text(R.string.store_setup_empty)).performScrollTo()
        rule.onNodeWithText(text(R.string.store_install)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `an optional field says so and does not hold the install back`() {
        val optional = meta.copy(setup = meta.setup.map { it.copy(optional = true) })
        show(loaded().copy(meta = optional))
        rule.onNodeWithText(text(R.string.store_setup_optional)).performScrollTo()
        rule.onNodeWithText(text(R.string.store_install)).performScrollTo().assertIsEnabled()
    }

    @Test
    fun `a filled-in secret is masked and install is allowed`() {
        show(loaded(mapOf("token" to "123:SECRET")))
        rule.onNodeWithText("123:SECRET").assertDoesNotExist()
        rule.onNodeWithText("••••••").performScrollTo()
        rule.onNodeWithText(text(R.string.store_install)).performScrollTo().assertIsEnabled().performClick()
        assertEquals(1, installs)
    }

    @Test
    fun `installing again asks first`() {
        show(loaded(mapOf("token" to "x")), copies = 1)
        rule.onNodeWithText(text(R.string.store_install)).performScrollTo().performClick()
        assertEquals(0, installs)
        rule.onNodeWithText(text(R.string.store_install_again_title)).assertExists()
    }

    @Test
    fun `a flow this build cannot run says why and cannot be installed`() {
        show(loaded(mapOf("token" to "x"), StoreCompatibility.NOT_IN_THIS_BUILD))
        rule.onNodeWithText(text(R.string.store_not_in_this_build)).assertExists()
        rule.onNodeWithText(text(R.string.store_install)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `where it sends data is listed`() {
        show(loaded())
        rule.onNodeWithText("• " + text(R.string.store_risk_host, "api.telegram.org")).performScrollTo()
    }

    @Test
    fun `the report link opens the store's form with the flow filled in`() {
        val intent = reportIntent("telegram-notify", 3)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        val uri = intent.data!!
        assertEquals("github.com", uri.host)
        assertEquals("/ADSFAaron/nexflow-flow-store/issues/new", uri.path)
        assertEquals("report-flow.yml", uri.getQueryParameter("template"))
        assertEquals("telegram-notify", uri.getQueryParameter("slug"))
        assertEquals("3", uri.getQueryParameter("version"))
        assertTrue(uri.scheme == "https")
    }
}
