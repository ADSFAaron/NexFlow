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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer

/**
 * The colours that mark an AI entry point: the theme's own primary → tertiary.
 *
 * This used to be Gemini's blue→purple→coral. The assistant is no longer Gemini-only (any
 * OpenAI-compatible service works), and a vendor's brand gradient on a feature that may be
 * talking to someone else's model says the wrong thing. Taking the colours from the theme
 * also keeps it legible under dynamic colour, which a fixed palette was not.
 */
@Composable
fun aiGradientColors(): List<Color> {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme.primary, scheme.tertiary) { listOf(scheme.primary, scheme.tertiary) }
}

/** [aiGradientColors] and back again, for sweeps that loop without a seam. */
@Composable
fun aiGradientLoop(): List<Color> {
    val colors = aiGradientColors()
    return remember(colors) { colors + colors.dropLast(1).reversed() + colors.first() }
}

/** Recolours the composable's own pixels (e.g. an [androidx.compose.material3.Icon]) with the AI gradient. */
@Composable
fun Modifier.aiGradientTint(): Modifier {
    val colors = aiGradientColors()
    val brush = remember(colors) { Brush.linearGradient(colors) }
    return this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithCache {
            onDrawWithContent {
                drawContent()
                drawRect(brush, blendMode = BlendMode.SrcAtop)
            }
        }
}
