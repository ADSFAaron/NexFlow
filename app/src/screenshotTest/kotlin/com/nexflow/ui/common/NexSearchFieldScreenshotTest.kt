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
package com.nexflow.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import com.nexflow.R
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.theme.NexFlowTheme

/**
 * The shared search box empty, with text, and with the longest placeholder in the app (the
 * Japanese "search or type a model"), on a bottom sheet's colour; then as the icon picker uses
 * it, on a dialog's colour, where the default container would be the same colour as the dialog
 * and vanish. Drawn 315dp wide, which is what a dialog's content area gives it on a 411dp phone:
 * the full Material 3 `SearchBar` keeps a 360dp minimum and would not fit there.
 */
@PreviewTest
@LocaleThemePreviews
@Composable
fun NexSearchFieldStates() {
    NexFlowTheme(dynamicColor = false) {
        Column {
            Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier
                        .width(315.dp)
                        .padding(16.dp),
                ) {
                    NexSearchField(
                        query = "",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.icon_search_hint),
                    )
                    NexSearchField(
                        query = "sonnet",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.icon_search_hint),
                    )
                    NexSearchField(
                        query = "",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.settings_ai_model_search),
                    )
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(
                    modifier = Modifier
                        .width(315.dp)
                        .padding(16.dp),
                ) {
                    NexSearchField(
                        query = "",
                        onQueryChange = {},
                        placeholder = stringResource(R.string.icon_search_hint),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
            }
        }
    }
}
