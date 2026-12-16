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
package com.nexflow.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import com.android.tools.screenshot.PreviewTest
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.PreviewSurface
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.update.UpdateInfo
import com.nexflow.update.UpdateState

/**
 * The update banner (a GitHub release with a version number, and Google Play, which names none)
 * and the About page's "Updates" rows. The "up to date" row is left out on purpose: it prints the
 * time of the last check, which would differ on every machine that renders it.
 */
private val github = UpdateInfo("1.9.1", "1.9.1", "https://example.test/releases/v1.9.1")
private val play = UpdateInfo("42", null, "market://details?id=x")

@PreviewTest
@LocaleThemePreviews
@Composable
fun UpdateBanners() {
    PreviewSurface {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            UpdateAvailableBanner(github, onUpdate = {}, onSkip = {})
            UpdateAvailableBanner(play, onUpdate = {}, onSkip = {})
        }
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun UpdateSettingsGroups() {
    PreviewSurface(padding = 0.dp, background = { SettingsDefaults.pageColor }) {
        Column {
            // GitHub build: a new version, with the switch for the automatic check.
            UpdateSettingsGroup(
                state = UpdateState.Available(github),
                managedExternally = false,
                autoCheckConfigurable = true,
                autoCheckEnabled = true,
                onCheck = {},
                onOpen = {},
                onAutoCheckChange = {},
            )
            Spacer(Modifier.height(8.dp))
            // Tracked by Obtainium, automatic check off.
            UpdateSettingsGroup(
                state = UpdateState.Idle,
                managedExternally = true,
                autoCheckConfigurable = true,
                autoCheckEnabled = false,
                onCheck = {},
                onOpen = {},
                onAutoCheckChange = {},
            )
            Spacer(Modifier.height(8.dp))
            // Play build: no switch; the check failed.
            UpdateSettingsGroup(
                state = UpdateState.Failed,
                managedExternally = false,
                autoCheckConfigurable = false,
                autoCheckEnabled = true,
                onCheck = {},
                onOpen = {},
                onAutoCheckChange = {},
            )
        }
    }
}
