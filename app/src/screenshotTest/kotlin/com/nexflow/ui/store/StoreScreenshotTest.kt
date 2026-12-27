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

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.android.tools.screenshot.PreviewTest
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreIndex
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreProblem
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.theme.NexFlowTheme

/**
 * The store list and a flow's page. The list carries every status a row can have (official, installed,
 * an update, a flow that needs a newer app) and the offline notice, since those are the longest
 * texts in the feature and the ones a translation is most likely to clip.
 */
private fun entry(
    slug: String,
    en: String,
    zh: String,
    official: Boolean = false,
    tags: List<String> = emptyList(),
    version: Int = 1,
    minApp: String = "1.7.1",
) = StoreIndex.Entry(
    slug = slug, version = version, author = "NexFlow", official = official,
    languages = mapOf(
        "en" to StoreMeta.Text(en, "Description of $en"),
        "zh-TW" to StoreMeta.Text(zh, "$zh 的說明"),
    ),
    tags = tags, minAppVersion = minApp, flavors = listOf("github", "play"),
    risks = emptyList(), setupCount = 0, bundle = "bundles/$slug-$version.json", sha256 = "",
)

private val listState = StoreUiState(
    loading = false,
    items = listOf(
        StoreItem(entry("bedtime-quiet", "Bedtime quiet", "睡前安靜模式", official = true, tags = listOf("sleep", "sound")), StoreCompatibility.OK, installedVersion = 1),
        StoreItem(entry("low-battery-saver", "Low battery saver", "低電量節電", official = true, tags = listOf("battery"), version = 2), StoreCompatibility.OK, installedVersion = 1),
        StoreItem(entry("home-wifi-ringer", "Home Wi-Fi ringer", "回家開鈴聲", tags = listOf("wifi", "sound")), StoreCompatibility.OK, installedVersion = null),
        StoreItem(entry("future-flow", "Needs a newer app", "需要更新的 App", minApp = "9.0.0"), StoreCompatibility.NEEDS_APP_UPDATE, installedVersion = null),
    ),
    featured = listOf("bedtime-quiet"),
)

@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreList() {
    NexFlowTheme(dynamicColor = false) {
        StoreContent(listState, onBack = {}, onFlowClick = {}, onRetry = {})
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreListOfflineShowingCache() {
    NexFlowTheme(dynamicColor = false) {
        StoreContent(listState.copy(problem = StoreProblem.OFFLINE), onBack = {}, onFlowClick = {}, onRetry = {})
    }
}

private val telegram = StoreIndex.Entry(
    slug = "telegram-notify", version = 3, author = "someone", official = false,
    languages = mapOf(
        "en" to StoreMeta.Text("Telegram notify", "Sends a Telegram message when you plug in the charger."),
        "zh-TW" to StoreMeta.Text("Telegram 通知", "插上充電器時傳一則 Telegram 訊息。"),
    ),
    tags = listOf("notify"), minAppVersion = "1.7.1", flavors = listOf("github", "play"),
    risks = listOf("HTTP_REQUEST"), setupCount = 2, bundle = "bundles/telegram-notify-3.json", sha256 = "",
)
private val meta = StoreJson.json.decodeFromString(
    StoreMeta.serializer(),
    """
    {"slug":"telegram-notify","version":3,"changelog":{"en":"Sends to a chat you pick."},"languages":{"en":{"title":"Telegram notify"},"zh-TW":{"title":"Telegram 通知"}},
     "setup":[
       {"id":"chat","target":{"kind":"action","item":"a1","key":"url"},"label":{"en":"Chat address","zh-TW":"聊天室網址"}},
       {"id":"token","target":{"kind":"action","item":"a1","key":"headers"},"label":{"en":"Bot token","zh-TW":"機器人金鑰"},"secret":true}]}
    """,
)
private val flow = FlowSerializer.decode(
    """
    {"schema_version":2,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"",
     "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
     "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
     "actions":[{"id":"a1","type":"HTTP_REQUEST","config":{"url":"https://api.telegram.org/x","method":"POST","headers":""},"order":0,"enabled":true}],
     "variables":[],
     "requirements":{"min_app_version":"1.8.0","flavors":["github","play"],"capabilities":[]},"execution":{}}
    """,
).getOrThrow()

private val detailState = StoreDetailState(
    loading = false, entry = telegram, compatibility = StoreCompatibility.OK, meta = meta, flow = flow,
    setupValues = mapOf("chat" to "https://api.telegram.org/bot/sendMessage", "token" to "123:SECRET"),
)

@Composable
private fun Detail(state: StoreDetailState, copies: Int = 0, updates: List<CopyUpdate> = emptyList()) {
    NexFlowTheme(dynamicColor = false) {
        StoreDetailContent(
            slug = telegram.slug, state = state, installedCopies = copies, updates = updates,
            onBack = {}, onRetry = {}, onSetupValue = { _, _ -> }, onInstall = {},
        )
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreDetail() = Detail(detailState, copies = 1)

/** One copy behind the store: what changed, what is newly asked, and the button is for the update. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreDetailUpdate() = Detail(
    detailState.copy(setupValues = emptyMap(), entry = telegram.copy(official = true)),
    copies = 1,
    updates = listOf(CopyUpdate("f1", "Telegram notify", 2, meta.setup.take(1))),
)

/** The verdict on top, and no way to install. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreDetailNotHere() = Detail(detailState.copy(compatibility = StoreCompatibility.NOT_IN_THIS_BUILD))

/** Every warning a flow that works other apps can carry, the longest texts on the page. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreDetailScreenSteps() {
    NexFlowTheme(dynamicColor = false) {
        Surface(color = SettingsDefaults.pageColor) {
            ScreenUseSection(
                ScreenUse(
                    does = listOf("Tap", "Type text"),
                    apps = listOf("Settings", "Example Notes"),
                    notFound = listOf("com.example.home"),
                    settings = true,
                    startsByItself = true,
                    testedOn = "Chinese (Taiwan) · Android 16 · samsung",
                    otherLanguage = "Japanese (Japan)" to "Chinese (Taiwan)",
                ),
            )
        }
    }
}
