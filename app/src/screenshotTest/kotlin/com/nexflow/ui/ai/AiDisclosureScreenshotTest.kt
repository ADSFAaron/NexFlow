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
package com.nexflow.ui.ai

import android.content.res.Configuration
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.nexflow.R
import com.nexflow.ui.PHONE
import com.nexflow.ui.PreviewSurface

/**
 * The notice before the first message goes to a service. The dialog is its own window, which
 * screenshots cannot capture, so this draws what is inside it — the same title, text and buttons,
 * on the dialog's colour and shape — to read the wording and the length in each language.
 * zh-TW is included here although the shared previews leave it out: it is the language the
 * wording was written in.
 */
@Preview(name = "zh-TW · light", locale = "zh-rTW", uiMode = Configuration.UI_MODE_NIGHT_NO, device = PHONE)
@Preview(name = "ja · light", locale = "ja", uiMode = Configuration.UI_MODE_NIGHT_NO, device = PHONE)
@Preview(name = "en · dark", locale = "en", uiMode = Configuration.UI_MODE_NIGHT_YES, device = PHONE)
annotation class DisclosurePreviews

@Composable
private fun DialogLook(disclosure: AiDisclosure) {
    PreviewSurface(padding = 24.dp) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(
                    text = stringResource(R.string.ai_disclosure_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                // An AlertDialog sets its text to bodyMedium; without this the preview is drawn larger.
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) { AiDisclosureText(disclosure) }
                Row(
                    horizontalArrangement = Arrangement.End,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 24.dp),
                ) {
                    TextButton(onClick = {}) { Text(stringResource(R.string.action_cancel)) }
                    TextButton(onClick = {}) { Text(stringResource(R.string.ai_disclosure_accept)) }
                }
            }
        }
    }
}

@PreviewTest
@DisclosurePreviews
@Composable
fun DisclosureGemini() = DialogLook(AiDisclosure.Gemini)

@PreviewTest
@DisclosurePreviews
@Composable
fun DisclosureOpenRouter() = DialogLook(AiDisclosure.OpenRouter)

@PreviewTest
@DisclosurePreviews
@Composable
fun DisclosureOtherService() = DialogLook(AiDisclosure.Custom("api.openai.com"))
