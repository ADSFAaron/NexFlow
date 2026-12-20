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
package com.nexflow.ui.flows

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.Storefront
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import com.nexflow.R

/**
 * The Flows page's "+" menu: every way of getting a flow into the list.
 *
 * Items run from the top down and the last one sits next to the "+", where the thumb already is.
 * That is the spot for "Create with AI" — the AI used to be a small star in the top bar that
 * nobody noticed, and what it does is the same job as everything else in this menu: add a flow.
 * (Official rule for this component: 2–6 items, and not together with an extended FAB.)
 *
 * Stateless so it can be tested without the page's ViewModel; [FlowsScreen] owns [expanded].
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FlowsFabMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    compactHeight: Boolean,
    recordingAvailable: Boolean,
    onStore: () -> Unit,
    onImport: () -> Unit,
    onRecord: () -> Unit,
    onNewFlow: () -> Unit,
    onAi: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Every item closes the menu first, then does its thing.
    fun act(action: () -> Unit): () -> Unit = {
        onExpandedChange(false)
        action()
    }

    FloatingActionButtonMenu(
        expanded = expanded,
        modifier = modifier,
        button = {
            // Compact height (phone in landscape, < 480dp tall): the large 96dp FAB's
            // expanded menu doesn't fit — the item column becomes scroll-constrained and
            // the close button overlaps the pills. Fall back to the baseline FAB size.
            ToggleFloatingActionButton(
                checked = expanded,
                onCheckedChange = onExpandedChange,
                containerSize = if (compactHeight) ToggleFloatingActionButtonDefaults.containerSize()
                else ToggleFloatingActionButtonDefaults.containerSizeLarge(),
                containerCornerRadius = if (compactHeight) ToggleFloatingActionButtonDefaults.containerCornerRadius()
                else ToggleFloatingActionButtonDefaults.containerCornerRadiusLarge(),
                // contentAlignment is left at the spec default (TopEnd): as the FAB morphs
                // into the 56dp close button it pins to the top-end of its box, so the X
                // stays flush with the menu pills' trailing edge (Keep-style) instead of
                // shrinking into the middle.
            ) {
                Icon(
                    Icons.Default.Add,
                    contentDescription = if (expanded) stringResource(R.string.flows_close_menu)
                    else stringResource(R.string.flows_open_actions),
                    // animateIcon animates both size AND color across checkedProgress, so the
                    // "x" flips to the on-checked content color (proper contrast on the checked
                    // container) instead of keeping the unchecked tint. rotate turns + into x.
                    modifier = with(ToggleFloatingActionButtonDefaults) {
                        Modifier
                            .animateIcon(
                                checkedProgress = { checkedProgress },
                                size = if (compactHeight) iconSize() else iconSizeLarge(),
                            )
                            .rotate(checkedProgress * 45f)
                    },
                )
            }
        },
    ) {
        FloatingActionButtonMenuItem(
            onClick = act(onStore),
            text = { Text(stringResource(R.string.store_open)) },
            icon = { Icon(Icons.Outlined.Storefront, contentDescription = null) },
        )
        FloatingActionButtonMenuItem(
            onClick = act(onImport),
            text = { Text(stringResource(R.string.settings_import_flow)) },
            icon = { Icon(Icons.Outlined.FileOpen, contentDescription = null) },
        )
        if (recordingAvailable) {
            FloatingActionButtonMenuItem(
                onClick = act(onRecord),
                text = { Text(stringResource(R.string.recording_start)) },
                icon = { Icon(Icons.Outlined.FiberManualRecord, contentDescription = null) },
            )
        }
        FloatingActionButtonMenuItem(
            onClick = act(onNewFlow),
            text = { Text(stringResource(R.string.flows_new_flow)) },
            icon = { Icon(Icons.Default.Add, contentDescription = null) },
        )
        // Last = next to the "+". A different container colour so it reads as "something
        // else" rather than a fifth way of doing the same thing by hand.
        FloatingActionButtonMenuItem(
            onClick = act(onAi),
            text = { Text(stringResource(R.string.flows_create_with_ai)) },
            icon = { Icon(Icons.Outlined.AutoAwesome, contentDescription = null) },
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        )
    }
}
