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

import androidx.compose.runtime.Composable
import com.android.tools.screenshot.PreviewTest
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.store.tools.StoreValidator
import com.nexflow.store.tools.SubmissionBuilder
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.theme.NexFlowTheme

/**
 * The three steps of "Submit to the store", plus the review that is refused. The longest texts
 * are the intro, the public-issue notice and the problem lines, which is where a translation
 * would clip.
 */
private fun field(kind: String, key: String, value: String, type: String, label: String, ask: Boolean = true, secret: Boolean = false) = SubmitField(
    StoreExport.Candidate(kind, "i-$key", key, value, type, secretByDefault = secret),
    askInstaller = ask,
    secret = secret,
    decided = true,
    label = label,
)

private val fields = listOf(
    field("trigger", "ssid", "Example-Home-5G", "WIFI", "Name of your Wi-Fi"),
    field("action", "headers", "Authorization: Bearer sk-live-123456", "HTTP_REQUEST", "API key", secret = true),
    field("action", "number", "+886912345678", "SEND_SMS", "Phone number"),
)

private val base = StoreSubmitState(
    loaded = true,
    flowName = "Home arrival",
    fields = fields,
    slug = "home-arrival",
    language = "en",
    title = "Home arrival",
    description = "Tells someone I am home when my phone joins the Wi-Fi.",
    tags = "home, wifi",
)

private val submission = StoreExport.Submission(
    meta = StoreJson.json.decodeFromString(
        StoreMeta.serializer(),
        """{"slug":"home-arrival","version":1,"languages":{"en":{"title":"Home arrival","description":"Tells someone I am home when my phone joins the Wi-Fi."}},
            "tags":["home","wifi"],"tested_on":{"language":"en","android":"16","brand":"Example"},
            "setup":[{"id":"ssid","target":{"kind":"trigger","item":"t1","key":"ssid"},"label":{"en":"Name of your Wi-Fi"}},
                     {"id":"headers","target":{"kind":"action","item":"a1","key":"headers"},"label":{"en":"API key"},"secret":true}]}""",
    ),
    flow = FlowSerializer.decode(
        """{"schema_version":2,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"","tags":[],
            "enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
            "triggers":[{"id":"t1","type":"MANUAL","config":{}}],"trigger_logic":"ANY","conditions":[],
            "actions":[],"variables":[],
            "requirements":{"min_app_version":"1.8.0","flavors":["github","play"],"capabilities":[]},"execution":{}}""",
    ).getOrThrow(),
)

/** One of each: asked of the installer, still undecided, and kept (which the store will refuse). */
@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreSubmitFields() {
    val mixed = fields.mapIndexed { index, f ->
        when (index) {
            1 -> f.copy(decided = false)
            2 -> f.copy(askInstaller = false)
            else -> f
        }
    }
    NexFlowTheme(dynamicColor = false) { StoreSubmitContent(base.copy(fields = mixed), onBack = {}, onNext = {}) }
}

/** A text on the author's screen: one that looks like their own, still open, and one asked of the installer. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreSubmitScreenTexts() {
    fun text(value: String, type: String, instead: String? = null) =
        ScreenTexts.Text(value, listOf(ScreenTexts.Use("a", type, "/config", value, ScreenTexts.Role.LOCATOR)), instead != null, instead)
    val state = base.copy(
        fields = emptyList(),
        apps = listOf("Settings (com.android.settings)"),
        texts = listOf(
            SubmitText(text("Example-Home-5G", "UI_TAP", instead = "Connected")),
            SubmitText(text("Alex", "UI_SET_TEXT"), choice = StoreExport.ScreenText.ASK, label = "Who to share it with"),
        ),
    )
    NexFlowTheme(dynamicColor = false) { StoreSubmitContent(state, onBack = {}, onNext = {}) }
}

/** Everything decided: the button names the step it leads to. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreSubmitFieldsDecided() {
    NexFlowTheme(dynamicColor = false) { StoreSubmitContent(base, onBack = {}, onNext = {}) }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreSubmitDetails() {
    NexFlowTheme(dynamicColor = false) {
        StoreSubmitContent(base.copy(step = SubmitStep.DETAILS, device = StoreMeta.TestedOn("en", "16", "Example")), onBack = {}, onNext = {})
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreSubmitReviewReady() {
    NexFlowTheme(dynamicColor = false) {
        StoreSubmitContent(
            base.copy(step = SubmitStep.REVIEW, built = SubmissionBuilder.Built(submission, emptyList(), listOf("HTTP_REQUEST", "SEND_SMS"))),
            onBack = {}, onNext = {},
        )
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun StoreSubmitReviewRefused() {
    NexFlowTheme(dynamicColor = false) {
        StoreSubmitContent(
            base.copy(
                step = SubmitStep.REVIEW,
                built = SubmissionBuilder.Built(
                    submission,
                    listOf(
                        StoreValidator.Finding(
                            "action[0] (SEND_SMS).number: personal data must be empty or a setup field",
                            StoreValidator.Reason.PERSONAL_DATA, "action", 0, "SEND_SMS", "number",
                        ),
                    ),
                    emptyList(),
                ),
            ),
            onBack = {}, onNext = {},
        )
    }
}
