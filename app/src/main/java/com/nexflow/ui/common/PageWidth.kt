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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** How wide a page may grow on a large window (unfolded foldable, tablet, landscape). */
enum class PageWidth(private val atDefaultFont: Dp) {
    /** A column of rows or text: past this the eye loses its line. */
    Reading(640.dp),

    /** Room for two columns of cards. */
    Grid(960.dp),

    /** The page lays itself out across the whole window. */
    Full(Dp.Unspecified),
    ;

    /** Larger text needs more room for the same line, so the limit grows with the font. */
    fun max(fontScale: Float): Dp = atDefaultFont * fontScale.coerceAtLeast(1f)

    val max: Dp
        @Composable get() = max(LocalDensity.current.fontScale)
}

/**
 * Keeps a page in the middle of a window wider than [width], with [background] on both sides.
 * On a narrower window the page fills it as if there were no frame.
 */
@Composable
fun PageFrame(
    width: PageWidth = PageWidth.Reading,
    background: Color = SettingsDefaults.pageColor,
    content: @Composable () -> Unit,
) {
    if (width == PageWidth.Full) {
        content()
        return
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(background)
            // Taken here: a page in the middle is not at the edge these belong to.
            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = width.max).fillMaxSize(), propagateMinConstraints = true) { content() }
    }
}
