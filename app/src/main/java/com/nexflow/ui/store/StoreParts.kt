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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsGroupScope
import com.nexflow.ui.common.SettingsItem

/*
 * What a flow's page and the submit wizard share, on top of the groups of tiles in SettingsList.kt:
 * the button at the bottom, the verdict at the top, and the tiles in between that only say something.
 */

/** The one thing to do next, in the same place on every page: at the bottom, above the keyboard. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BottomAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val height = ButtonDefaults.MediumContainerHeight
    // Solid, so nothing shows through, and clear of the gesture area. The page ends where it begins.
    Surface(color = SettingsDefaults.pageColor, modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = onClick,
            shapes = ButtonDefaults.shapesFor(height),
            enabled = enabled,
            contentPadding = ButtonDefaults.contentPaddingFor(height),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .heightIn(min = height),
        ) {
            Text(text, style = ButtonDefaults.textStyleFor(height), textAlign = TextAlign.Center)
        }
    }
}

/** The verdict, the first thing on the page: a colour of its own, since the tiles under it are only its details. */
@Composable
internal fun StatusCard(text: String, ok: Boolean) {
    Surface(
        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
            // It can appear while the reader is elsewhere on the page.
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(20.dp),
        ) {
            Icon(if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.Warning, contentDescription = null)
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** What a step is about, on the page itself: it speaks for all the groups under it. */
@Composable
internal fun StepIntro(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
    )
}

/** Between groups that have no heading of their own to keep them apart. */
internal val GroupGap = Modifier.padding(top = 16.dp)

/** Something to know before going on, as a tile of the group it is about. */
@Composable
internal fun NoticeItem(shapes: ListItemShapes, text: String, error: Boolean) {
    SettingsItem(
        shapes = shapes,
        title = text,
        leading = {
            Icon(
                if (error) Icons.Outlined.Warning else Icons.Outlined.Info,
                contentDescription = null,
                tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        },
    )
}

/** The icon of a tile that does something: in the accent colour, unless it cannot be used now. */
@Composable
internal fun ActionIcon(icon: ImageVector, enabled: Boolean) {
    Icon(icon, contentDescription = null, tint = if (enabled) MaterialTheme.colorScheme.primary else LocalContentColor.current)
}

/** A name and what it is; nothing at all when there is nothing to say. */
internal fun SettingsGroupScope.fact(title: Int, value: String) {
    if (value.isEmpty()) return
    item { shapes -> SettingsItem(shapes, title = stringResource(title), summary = value) }
}
