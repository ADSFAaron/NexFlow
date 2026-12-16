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

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.nexflow.R
import com.nexflow.ui.common.SettingsGroup
import com.nexflow.ui.common.SettingsItem
import com.nexflow.ui.common.SettingsSwitchItem
import com.nexflow.update.UpdateInfo
import com.nexflow.update.UpdateState

/** The one-line "a new version exists" text, with or without a version number to name. */
@Composable
fun updateAvailableText(info: UpdateInfo): String =
    if (info.displayVersion != null) {
        stringResource(R.string.about_update_available, info.displayVersion)
    } else {
        stringResource(R.string.about_update_available_play)
    }

/**
 * Sends the user to where the update is. [UpdateInfo.uri] is built by the app (a release page or
 * a store page), so this opens only what the app itself decided on; if nothing handles it, the
 * fallback (the store's web page) gets one try.
 */
fun openUpdate(context: Context, info: UpdateInfo) {
    val targets = listOfNotNull(info.uri, info.fallbackUri)
    for (target in targets) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, target.toUri()))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the next one.
        }
    }
}

/** A banner above the flow list: a newer version exists. [onUpdate] opens it, [onSkip] hides this one. */
@Composable
fun UpdateAvailableBanner(
    info: UpdateInfo,
    onUpdate: () -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Sized from the text beside it, so it follows the user's font scale.
    val iconSize = with(LocalDensity.current) { MaterialTheme.typography.bodySmall.fontSize.toDp() * 1.3f }
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
        ) {
            Icon(Icons.Outlined.SystemUpdate, contentDescription = null, modifier = Modifier.size(iconSize))
            Spacer(Modifier.width(10.dp))
            Text(
                updateAvailableText(info),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onSkip) { Text(stringResource(R.string.update_skip)) }
            TextButton(onClick = onUpdate) { Text(stringResource(R.string.update_action)) }
        }
    }
}

/**
 * The About page's "Updates" group: a row that checks (and, once there is a new version, opens
 * it), and — when the user may decide — a switch for the automatic check.
 */
@Composable
fun UpdateSettingsGroup(
    state: UpdateState,
    managedExternally: Boolean,
    autoCheckConfigurable: Boolean,
    autoCheckEnabled: Boolean,
    onCheck: () -> Unit,
    onOpen: (UpdateInfo) -> Unit,
    onAutoCheckChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    SettingsGroup(title = stringResource(R.string.about_update_group)) {
        item { shapes ->
            val available = state as? UpdateState.Available
            SettingsItem(
                shapes = shapes,
                title = stringResource(R.string.about_update_check),
                summary = updateSummary(context, state, managedExternally),
                leading = { Icon(Icons.Outlined.Autorenew, contentDescription = null) },
                trailing = when {
                    state is UpdateState.Checking -> {
                        { CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp) }
                    }

                    available != null -> {
                        { Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null) }
                    }

                    else -> null
                },
                onClick = {
                    when {
                        available != null -> onOpen(available.info)
                        state !is UpdateState.Checking -> onCheck()
                    }
                },
            )
        }
        if (autoCheckConfigurable) {
            item { shapes ->
                SettingsSwitchItem(
                    shapes = shapes,
                    title = stringResource(R.string.about_update_auto),
                    summary = stringResource(R.string.about_update_auto_desc),
                    checked = autoCheckEnabled,
                    onCheckedChange = onAutoCheckChange,
                )
            }
        }
    }
}

@Composable
private fun updateSummary(context: Context, state: UpdateState, managedExternally: Boolean): String = when {
    state is UpdateState.Checking -> stringResource(R.string.about_update_checking)
    state is UpdateState.Available -> updateAvailableText(state.info)
    state is UpdateState.Failed -> stringResource(R.string.about_update_failed)
    managedExternally -> stringResource(R.string.about_update_managed)
    state is UpdateState.UpToDate -> stringResource(
        R.string.about_update_up_to_date,
        DateUtils.formatDateTime(
            context,
            state.checkedAt,
            // 12/15 11:36 PM, not "December 15 at 11:36 PM": the sentence around it is already long.
            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NUMERIC_DATE or
                DateUtils.FORMAT_NO_YEAR,
        ),
    )

    else -> stringResource(R.string.about_update_idle)
}
