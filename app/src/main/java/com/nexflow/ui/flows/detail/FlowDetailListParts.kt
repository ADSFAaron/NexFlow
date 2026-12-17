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
package com.nexflow.ui.flows.detail

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.nexflow.R
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.inContainerColors
import com.nexflow.ui.common.settingsItemPadding
import com.nexflow.ui.common.settingsItemShapes

// The building blocks the flow detail page lays its sections out with: the rounded card group,
// the "+ Add" row, a trigger/action row, section headers and footers, and the searchable bottom
// sheet that picks a trigger, condition or action type.

// ---------------------------------------------------------------------------
// Segmented rounded card group (M3 expressive list style): first/last items get
// large corners, middle items small ones, separated by a 2dp gap.
// ---------------------------------------------------------------------------

@Composable
internal fun GroupedItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    dragging: Boolean = false,
    onClick: (() -> Unit)? = null,
    dragModifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    // The settings tiles' shapes and gap, so a section reads as one group like theirs.
    val shape = settingsItemShapes(index, count).shape

    val primary = MaterialTheme.colorScheme.primary
    // Highlight ON snaps so the "currently executing" marker tracks the engine with zero
    // lag; highlight OFF eases out on the effects token (M3: color/elevation = effects).
    val colorEffects = MaterialTheme.motionScheme.defaultEffectsSpec<Color>()
    // A container role and its matching "on" colour, not primary at 18% alpha over the row.
    // The translucent version let the row's 8dp shadow show straight through the surface — a
    // grey smear under the text that read as two overlapping cards in light theme, and was
    // invisible in dark theme, which is why it survived this long. It also left the text on
    // onSurface over a blue wash. M3 states are colour roles, not alpha and shadow.
    val surfaceColor by animateColorAsState(
        targetValue = if (highlighted) MaterialTheme.colorScheme.primaryContainer
                      else SettingsDefaults.tileColor,
        animationSpec = if (highlighted) snap() else colorEffects,
        label = "item_bg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer
                      else MaterialTheme.colorScheme.onSurface,
        animationSpec = if (highlighted) snap() else colorEffects,
        label = "item_fg",
    )
    val borderColor by animateColorAsState(
        targetValue = if (highlighted) primary else androidx.compose.ui.graphics.Color.Transparent,
        animationSpec = if (highlighted) snap() else colorEffects,
        label = "item_border",
    )

    // Smooth "lift" feedback while the row is being dragged (official pattern:
    // animate Surface shadowElevation on isDragging — no graphicsLayer/scale,
    // which would composite into a separate layer and ghost during the drag).
    val dragElevation by animateDpAsState(
        targetValue = if (dragging) 8.dp else 0.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "item_drag_elevation",
    )

    val rowModifier = modifier
        .fillMaxWidth()
        .settingsItemPadding(index)
        .then(if (highlighted) Modifier.zIndex(1f) else Modifier)
        .then(dragModifier)
        .border(width = 2.dp, color = borderColor, shape = shape)

    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = surfaceColor,
            contentColor = contentColor,
            // Only a drag lifts a row now; being the executing row is said in colour.
            shadowElevation = dragElevation,
            modifier = rowModifier,
        ) { content() }
    } else {
        Surface(
            shape = shape,
            color = surfaceColor,
            contentColor = contentColor,
            shadowElevation = dragElevation,
            modifier = rowModifier,
        ) { content() }
    }
}

/** Centered "+ Add …" row used as the trailing segment of each group. */
@Composable
internal fun AddRowContent(label: String, icon: ImageVector = Icons.Default.Add) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

// ---------------------------------------------------------------------------
// Reusable row for a single trigger or action
// ---------------------------------------------------------------------------

/**
 * One trigger, condition, action or variable. The whole row opens its editor (the tile is the
 * button, as on the settings pages), so the only thing at its end is the branch "+" — the one
 * action a row has that is not "edit this".
 */
@Composable
internal fun TriggerOrActionRow(
    icon: @Composable () -> Unit,
    headline: String,
    supporting: String,
    isExecuting: Boolean = false,
    onAddBranchAction: (() -> Unit)? = null,
) {
    ListItem(
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                icon()
                androidx.compose.animation.AnimatedVisibility(
                    visible = isExecuting,
                    enter = fadeIn() + scaleIn(),
                    exit = fadeOut() + scaleOut(),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(40.dp),
                        strokeWidth = 3.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
        headlineContent = { Text(headline) },
        // Two lines: a step's summary names its target and the fallback tried when it is missing.
        supportingContent = { Text(supporting, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = onAddBranchAction?.let { onAdd ->
            {
                IconButton(onClick = onAdd) {
                    Icon(
                        Icons.Default.Add,
                        contentDescription = stringResource(R.string.fd_add_branch_action),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        },
    )
}

// ---------------------------------------------------------------------------
// Section header
// ---------------------------------------------------------------------------

// internal: app/src/test checks every header is the same height.
@Composable
internal fun SectionHeader(title: String, trailing: (@Composable () -> Unit)? = null) {
    // SettingsGroupTitle's type and colour, plus a slot for the trigger logic toggle. Every
    // header is as tall as the one carrying the toggle (its 40dp buttons in a 48dp touch
    // target), so the title-to-tiles distance is the same in all four sections; it used to
    // grow wherever the toggle appeared.
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (trailing != null) {
            // The toggle's button group measures 52dp, taller than the header: left to size the
            // row, it pushed this section's tiles 4dp below every other section's. It is
            // centred in the header's own height instead, free to draw past it by those few dp.
            Box(Modifier.height(48.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.wrapContentHeight(unbounded = true)) { trailing() }
            }
        }
    }
}

/** An explanation under a section's tiles, styled as a settings group's footer. */
@Composable
internal fun SectionFooter(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp),
    )
}

// ---------------------------------------------------------------------------
// Trigger/action picker — full-height sheet with search and category groups
// ---------------------------------------------------------------------------

internal data class PickerEntry<T>(
    val type: T,
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val description: String,
    val categoryLabel: String,
    val categoryOrder: Int,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T : Any> SearchPickerSheet(
    entries: List<PickerEntry<T>>,
    searchPlaceholder: String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var query by rememberSaveable { mutableStateOf("") }

    val grouped = remember(entries) {
        entries.sortedBy { it.categoryOrder }.groupBy { it.categoryLabel }.toList()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, scrimColor = Color.Transparent) {
        Column(
            modifier = Modifier
                .fillMaxHeight(0.92f)
                .imePadding(),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(searchPlaceholder) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.fd_clear_search))
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 4.dp),
            )

            val q = query.trim()
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                if (q.isEmpty()) {
                    grouped.forEach { (categoryLabel, categoryEntries) ->
                        item(key = "header_$categoryLabel") {
                            Text(
                                categoryLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                            )
                        }
                        items(categoryEntries, key = { it.type.toString() }) { entry ->
                            PickerRow(
                                entry = entry,
                                onClick = { onSelect(entry.type) },
                                modifier = Modifier.animateItem(),
                            )
                        }
                    }
                } else {
                    val matches = entries.filter { entry ->
                        entry.label.contains(q, ignoreCase = true) ||
                            entry.description.contains(q, ignoreCase = true)
                    }
                    if (matches.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.fd_nothing_matches, q),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
                    }
                    // Same keys as the grouped branch, so rows reflow smoothly as the
                    // user types instead of the whole list snapping to the filtered set.
                    items(matches, key = { it.type.toString() }) { entry ->
                        PickerRow(
                            entry = entry,
                            onClick = { onSelect(entry.type) },
                            modifier = Modifier.animateItem(),
                        )
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
internal fun <T> PickerRow(
    entry: PickerEntry<T>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ListItem(
        colors = ListItemDefaults.inContainerColors(),
        leadingContent = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            ) {
                Icon(
                    entry.icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(22.dp),
                )
            }
        },
        headlineContent = { Text(entry.label) },
        supportingContent = {
            Text(entry.description, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        modifier = modifier.clickable(onClick = onClick),
    )
}
