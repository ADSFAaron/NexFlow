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

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Wide enough for two cards of about 260dp each. */
private val TwoColumnsFrom = 560.dp

/** Columns of flow cards in [available] width. A larger font keeps one column for longer. */
internal fun flowColumns(available: Dp, fontScale: Float): Int =
    if (available >= TwoColumnsFrom * fontScale.coerceAtLeast(1f)) 2 else 1

/** 16dp to the page's edges and 8dp between two cards. [index] counts the cards only. */
internal fun Modifier.flowCellPadding(index: Int, columns: Int): Modifier {
    val column = index % columns
    return padding(
        start = if (column == 0) 16.dp else 4.dp,
        end = if (column == columns - 1) 16.dp else 4.dp,
    )
}
