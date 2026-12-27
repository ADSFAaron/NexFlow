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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreInstallError
import com.nexflow.data.store.StoreProblem
import com.nexflow.testing.decodeV1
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

    private val flow = decodeV1(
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
        // Says what is missing, since the field may be further down the page than the reader has got.
        rule.onNodeWithText(text(R.string.store_install_pending, 1)).assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithText(text(R.string.store_install)).assertDoesNotExist()
    }

    @Test
    fun `an optional field says so and does not hold the install back`() {
        val optional = meta.copy(setup = meta.setup.map { it.copy(optional = true) })
        show(loaded().copy(meta = optional))
        rule.onNodeWithText(text(R.string.store_setup_optional)).performScrollTo()
        rule.onNodeWithText(text(R.string.store_install)).assertIsEnabled()
    }

    @Test
    fun `a filled-in secret is masked and install is allowed`() {
        show(loaded(mapOf("token" to "123:SECRET")))
        rule.onNodeWithText("123:SECRET").assertDoesNotExist()
        rule.onNodeWithText("••••••").performScrollTo()
        rule.onNodeWithText(text(R.string.store_install)).assertIsEnabled().performClick()
        assertEquals(1, installs)
    }

    @Test
    fun `installing again asks first`() {
        show(loaded(mapOf("token" to "x")), copies = 1)
        rule.onNodeWithText(text(R.string.store_install_another)).performClick()
        assertEquals(0, installs)
        rule.onNodeWithText(text(R.string.store_install_again_title)).assertExists()
    }

    @Test
    fun `a flow this build cannot run says why and cannot be installed`() {
        show(loaded(mapOf("token" to "x"), StoreCompatibility.NOT_IN_THIS_BUILD))
        rule.onNodeWithText(text(R.string.store_not_in_this_build)).assertExists()
        rule.onNodeWithText(text(R.string.store_install)).assertIsNotEnabled()
    }

    @Test
    fun `where it sends data is listed`() {
        show(loaded())
        rule.onNodeWithText(text(R.string.store_risk_host, "api.telegram.org")).performScrollTo()
    }

    private fun flowWith(vararg actions: String) = decodeV1(
        """
        {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"",
         "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
         "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
         "actions":[${actions.withIndex().joinToString { (i, a) -> """{"id":"a$i","order":$i,"enabled":true,$a}""" }}],
         "variables":[]}
        """,
    ).getOrThrow()

    private fun assertConnectsTo(address: String) =
        rule.onNodeWithText(text(R.string.store_risk_host, address)).performScrollTo()

    @Test
    fun `a variable in an address does not take it off the list`() {
        show(
            loaded().copy(
                flow = flowWith(
                    """"type":"HTTP_REQUEST","config":{"url":"https://api.example.com/{{page}}","method":"GET"}""",
                    """"type":"OPEN_URL","config":{"url":"https://{{region}}@example.org/v1"}""",
                ),
            ),
        )
        assertConnectsTo("api.example.com")
        assertConnectsTo("https://{{region}}@example.org/v1")
    }

    @Test
    fun `the link a notification opens is listed`() {
        show(
            loaded().copy(
                flow = flowWith(
                    """"type":"NOTIFICATION","config":{"title":"t","tap_action":"{{mode}}","tap_url":"https://www.example.com@other.example/"}""",
                ),
            ),
        )
        assertConnectsTo("other.example")
    }

    private val newField = meta.setup.single().copy(id = "chat", label = mapOf("en" to "Chat id"), secret = false)
    private var updated = mutableListOf<String>()
    private var asCopy = mutableListOf<String>()
    private var dismissed = 0

    private fun showUpdates(state: StoreDetailState, updates: List<CopyUpdate>) = rule.setContent {
        StoreDetailContent(
            slug = entry.slug, state = state, installedCopies = updates.size,
            onBack = {}, onRetry = {}, onSetupValue = { _, _ -> }, onInstall = {},
            updates = updates, onUpdate = { updated += it }, onInstallAsNewCopy = { asCopy += it },
            onDismissNotice = { dismissed++ },
        )
    }

    @Test
    fun `an old copy offers an update that names the versions`() {
        showUpdates(loaded(), listOf(CopyUpdate("f1", "My notify", 2, emptyList())))
        rule.onNodeWithText(text(R.string.store_update_copy, "My notify", 2, 3)).performScrollTo()
        rule.onNodeWithText(text(R.string.store_update_action)).assertIsEnabled().performClick()
        assertEquals(listOf("f1"), updated)
    }

    @Test
    fun `an update says what the new version changed`() {
        val state = loaded().copy(meta = meta.copy(changelog = mapOf("en" to "Sends to a chat you pick.")))
        showUpdates(state, listOf(CopyUpdate("f1", "My notify", 2, emptyList())))
        rule.onNodeWithText(text(R.string.store_update_changes, 3)).performScrollTo()
        rule.onNodeWithText("Sends to a chat you pick.").performScrollTo()
    }

    @Test
    fun `an update without a changelog shows no empty heading`() {
        showUpdates(loaded(), listOf(CopyUpdate("f1", "My notify", 2, emptyList())))
        rule.onNodeWithText(text(R.string.store_update_changes, 3)).assertDoesNotExist()
    }

    @Test
    fun `what changed is not shown to someone with nothing to update`() {
        showUpdates(loaded().copy(meta = meta.copy(changelog = mapOf("en" to "Sends to a chat you pick."))), emptyList())
        rule.onNodeWithText("Sends to a chat you pick.").assertDoesNotExist()
    }

    @Test
    fun `a field the new version added has to be answered before updating`() {
        val copy = CopyUpdate("f1", "My notify", 2, listOf(newField))
        showUpdates(loaded(), listOf(copy))
        rule.onNodeWithText(text(R.string.store_update_action)).assertDoesNotExist()
        rule.onAllNodesWithText(text(R.string.store_install_pending, 1)).onLast().assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), updated)
    }

    @Test
    fun `once the new field is answered the update can go ahead`() {
        val copy = CopyUpdate("f1", "My notify", 2, listOf(newField))
        showUpdates(loaded(mapOf("chat" to "42")), listOf(copy))
        rule.onNodeWithText(text(R.string.store_update_action)).assertIsEnabled().performClick()
        assertEquals(listOf("f1"), updated)
    }

    private val old = CopyUpdate("f1", "My notify", 2, emptyList())

    @Test
    fun `with a copy to update, the button updates it and another copy is a separate choice`() {
        showUpdates(loaded(mapOf("token" to "x")), listOf(old))
        rule.onNodeWithText(text(R.string.store_update_action)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.store_install)).assertDoesNotExist()

        rule.onNodeWithText(text(R.string.store_install_another)).performScrollTo().performClick()
        rule.onNodeWithText(text(R.string.store_install_again_title)).assertExists()
        assertEquals(emptyList<String>(), updated)
    }

    @Test
    fun `what the update asks is not asked a second time for another copy`() {
        val token = meta.setup.single()
        showUpdates(loaded(), listOf(old.copy(newFields = listOf(token))))
        rule.onAllNodesWithText("Bot token").assertCountEquals(1)
        rule.onNodeWithText(text(R.string.store_setup_title)).assertDoesNotExist()
        rule.onNodeWithText(text(R.string.store_install_another)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun `several old copies are updated one by one`() {
        showUpdates(loaded(), listOf(old, old.copy(flowId = "f2", name = "Second")))
        rule.onAllNodesWithText(text(R.string.store_update_action)).assertCountEquals(2)[1].performScrollTo().performClick()
        assertEquals(listOf("f2"), updated)
    }

    @Test
    fun `a copy is not updated to a version this phone cannot run`() {
        showUpdates(loaded(compatibility = StoreCompatibility.NEEDS_APP_UPDATE), listOf(old))
        rule.onNodeWithText(text(R.string.store_needs_app_update)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.store_update_action)).assertIsNotEnabled().performClick()
        assertEquals(emptyList<String>(), updated)
    }

    @Test
    fun `a flow that could not be loaded can be tried again`() {
        var retries = 0
        rule.setContent {
            StoreDetailContent(
                slug = entry.slug, state = StoreDetailState(loading = false, entry = entry, problem = StoreProblem.OFFLINE), installedCopies = 0,
                onBack = {}, onRetry = { retries++ }, onSetupValue = { _, _ -> }, onInstall = {},
            )
        }
        rule.onNodeWithText(text(R.string.store_problem_offline)).assertIsDisplayed()
        rule.onNodeWithText(text(R.string.action_retry)).assertIsDisplayed().performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `what came of the button is brought into view`() {
        val state = mutableStateOf(loaded(mapOf("token" to "x")))
        rule.setContent {
            StoreDetailContent(
                slug = entry.slug, state = state.value, installedCopies = 0,
                onBack = {}, onRetry = {}, onSetupValue = { _, _ -> }, onInstall = {},
            )
        }
        rule.onNodeWithText(text(R.string.store_install_note)).performScrollTo()
        state.value = state.value.copy(installError = StoreInstallError.VariableInSetup(emptyList()))
        rule.onNodeWithText(text(R.string.store_install_variable)).assertIsDisplayed()
    }

    @Test
    fun `no old copy means no update section`() {
        showUpdates(loaded(), emptyList())
        rule.onNodeWithText(text(R.string.store_update_title)).assertDoesNotExist()
    }

    @Test
    fun `a copy the user changed asks before anything is installed`() {
        showUpdates(loaded().copy(notice = UpdateNotice.Modified("f1")), listOf(CopyUpdate("f1", "My notify", 2, emptyList())))

        rule.onNodeWithText(text(R.string.store_update_modified_title)).assertExists()
        rule.onNodeWithText(text(R.string.store_update_save_copy)).performClick()

        assertEquals(listOf("f1"), asCopy)
        assertEquals("the question is closed", 1, dismissed)
        assertEquals("nothing was updated in place", emptyList<String>(), updated)
    }

    @Test
    fun `keeping mine installs nothing`() {
        showUpdates(loaded().copy(notice = UpdateNotice.Modified("f1")), listOf(CopyUpdate("f1", "My notify", 2, emptyList())))
        rule.onNodeWithText(text(R.string.store_update_keep_mine)).performClick()
        assertEquals(emptyList<String>(), asCopy)
        assertEquals(1, dismissed)
    }

    @Test
    fun `an update that was switched off for more risk says so`() {
        showUpdates(loaded().copy(notice = UpdateNotice.Updated(3, disabledForChange = true)), emptyList())
        rule.onNodeWithText(text(R.string.store_update_done, 3)).performScrollTo()
        rule.onNodeWithText(text(R.string.store_update_disabled_changed)).performScrollTo()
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
