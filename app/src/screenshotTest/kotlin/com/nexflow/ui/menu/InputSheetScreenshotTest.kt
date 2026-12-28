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
package com.nexflow.ui.menu

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.input.TextFieldValue
import com.android.tools.screenshot.PreviewTest
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.theme.NexFlowTheme

/** The inside of the ASK_INPUT sheet; the sheet itself is a window the renderer doesn't draw. */
@Composable
private fun InputPreview(title: String, text: String, numeric: Boolean) {
    NexFlowTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            InputSheetContent(
                flowName = "Daily expense log",
                title = title,
                field = TextFieldValue(text),
                numeric = numeric,
                onFieldChange = {},
                onSubmit = {},
                onCancel = {},
            )
        }
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun InputSheetText() = InputPreview("What did you buy?", "Coffee beans", numeric = false)

/** Not a number yet, so OK is disabled. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun InputSheetNumberEmpty() = InputPreview("How much was it?", "", numeric = true)
