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

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBoxScope
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * One row of an expressive menu ([NexMenu], [NexExposedMenu]).
 *
 * ## Why a list, and not `DropdownMenuItem` calls in the menu body
 *
 * The menus follow the Material 3 Expressive spec (https://m3.material.io/components/menus): the
 * rows sit in a rounded group, the first and last row take the group's corners, and the row you
 * are on is drawn in the selected shape. The library gets those corners from
 * `MenuDefaults.itemShape(index, count)`, so every row has to know where it is and how many rows
 * there are. Written as separate `DropdownMenuItem` calls, a conditional row (`if (v1) { … }`)
 * makes the index and the count wrong, and nothing fails — the corners are just quietly off.
 *
 * So a menu is described as data and drawn in one pass, and the position comes from the list:
 *
 * ```
 * NexMenu(
 *     expanded = open,
 *     onDismissRequest = { open = false },
 *     items = buildList {
 *         add(NexMenuItem(text = "Edit", icon = Icons.Outlined.Edit, onClick = { … }))
 *         if (canPublish) add(NexMenuItem(text = "Publish", onClick = { … }))
 *     },
 * )
 * ```
 *
 * The rest of the reasoning, and what this deliberately does not cover (groups, supporting text,
 * vibrant colours, submenus), is in docs/ARCHITECTURE.md, section "選單".
 *
 * @param selected `null` for an action row (copy, edit, share). `true`/`false` for a row in a
 *   pick-one menu (an operator, a type, an app): the row whose value is current is `true` and gets
 *   the selected shape, colour and a check mark.
 * @param label the row's content. Use the `text` overload below unless the row needs more than a
 *   string (the variable pickers draw a coloured icon and a tag).
 */
@Immutable
class NexMenuItem(
    val onClick: () -> Unit,
    val icon: ImageVector? = null,
    val selected: Boolean? = null,
    val enabled: Boolean = true,
    val label: @Composable () -> Unit,
)

/**
 * A row whose label is plain text. Named like the class on purpose, so call sites read
 * `NexMenuItem(text = …, onClick = …)` for the common case and `NexMenuItem(label = { … }, …)`
 * for a custom one.
 */
fun NexMenuItem(
    text: String,
    onClick: () -> Unit,
    icon: ImageVector? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
): NexMenuItem = NexMenuItem(onClick, icon, selected, enabled) { Text(text) }

/**
 * A menu anchored to the composable it is declared next to (an overflow button, a trailing icon).
 * Replaces `DropdownMenu`, which still draws the Material 3 baseline menu.
 *
 * The group scrolls when it is taller than the window, as `DropdownMenu` did — the variable
 * pickers can list every variable a flow declares.
 */
@Composable
fun NexMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<NexMenuItem>,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    DropdownMenuPopup(expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier) {
        DropdownMenuGroup(
            shapes = MenuDefaults.groupShapes(),
            modifier = Modifier.verticalScroll(scrollState),
        ) {
            NexMenuRows(items)
        }
    }
}

/**
 * The popup of an `ExposedDropdownMenuBox` (a read-only text field that opens a pick-one list).
 * Every row is a single-choice row; [NexMenuItem.selected] marks the current value.
 */
@Composable
fun ExposedDropdownMenuBoxScope.NexExposedMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    items: List<NexMenuItem>,
) {
    ExposedDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        containerColor = MenuDefaults.groupStandardContainerColor,
        shape = MenuDefaults.standaloneGroupShape,
    ) {
        items.forEachIndexed { index, item ->
            SelectableDropdownMenuItem(
                selected = item.selected == true,
                onClick = item.onClick,
                // The anchor text field is bodyLarge; the rows should read as its options.
                text = { ProvideBodyLarge(item.label) },
                shapes = MenuDefaults.itemShape(index, items.size),
                enabled = item.enabled,
                leadingIcon = item.icon?.let { icon -> { MenuIcon(icon) } },
                selectedLeadingIcon = { MenuIcon(Icons.Filled.Check) },
                contentPadding = ExposedDropdownMenuDefaults.ItemContentPadding,
            )
        }
    }
}

@Composable
private fun NexMenuRows(items: List<NexMenuItem>) {
    items.forEachIndexed { index, item ->
        val shapes = MenuDefaults.itemShape(index, items.size)
        val leadingIcon: @Composable (() -> Unit)? = item.icon?.let { icon -> { MenuIcon(icon) } }
        if (item.selected == null) {
            DropdownMenuItem(
                onClick = item.onClick,
                text = item.label,
                shape = shapes.shape,
                enabled = item.enabled,
                leadingIcon = leadingIcon,
            )
        } else {
            SelectableDropdownMenuItem(
                selected = item.selected,
                onClick = item.onClick,
                text = item.label,
                shapes = shapes,
                enabled = item.enabled,
                leadingIcon = leadingIcon,
                selectedLeadingIcon = { MenuIcon(Icons.Filled.Check) },
            )
        }
    }
}

@Composable
private fun MenuIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(MenuDefaults.LeadingIconSize))
}

@Composable
private fun ProvideBodyLarge(content: @Composable () -> Unit) {
    ProvideTextStyle(MaterialTheme.typography.bodyLarge, content)
}
