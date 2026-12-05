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
package com.nexflow.core.automation.ui

import com.nexflow.core.flowschema.CoordinateSpace
import com.nexflow.core.flowschema.GesturePoint
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.SourceGeometry
import kotlin.math.ceil
import kotlin.math.floor

/** Maps coordinates only when the necessary bounds and orientation are known. */
object CoordinateMapper {
    fun contentRegion(region: Region, content: UiBounds): UiBounds? {
        if (!content.hasArea() || region.left !in 0.0..1.0 || region.right !in 0.0..1.0 ||
            region.top !in 0.0..1.0 || region.bottom !in 0.0..1.0 ||
            region.left >= region.right || region.top >= region.bottom
        ) return null

        return UiBounds(
            floor(content.left + region.left * width(content)).toInt(),
            floor(content.top + region.top * height(content)).toInt(),
            ceil(content.left + region.right * width(content)).toInt(),
            ceil(content.top + region.bottom * height(content)).toInt(),
        )
    }

    fun contentPoint(point: GesturePoint, content: UiBounds): GesturePoint? {
        if (!content.hasArea() || point.x !in 0.0..1.0 || point.y !in 0.0..1.0) return null
        return GesturePoint(
            (content.left + point.x * width(content)).coerceAtMost((content.right - 1).toDouble()),
            (content.top + point.y * height(content)).coerceAtMost((content.bottom - 1).toDouble()),
        )
    }

    /**
     * Maps a point in an explicitly aligned capture or recording. For a cropped capture,
     * [viewport] is the rectangle occupied by that capture in the destination coordinate space.
     * The caller supplies the guard and the known viewport. Rotated input needs recalibration.
     */
    fun capturedPoint(
        point: GesturePoint,
        source: SourceGeometry,
        destinationRotation: Int,
        destinationDisplayId: Int,
        viewport: UiBounds,
    ): GesturePoint? {
        if (!viewport.hasArea() || source.width <= 0 || source.height <= 0 ||
            source.displayId != 0 || destinationDisplayId != 0 ||
            source.rotation !in setOf(0, 90, 180, 270) || source.rotation != destinationRotation ||
            !point.x.isFinite() || !point.y.isFinite() ||
            point.x < 0 || point.x >= source.width || point.y < 0 || point.y >= source.height
        ) return null

        // An unexplained aspect-ratio change could be a letterbox or a crop.
        val scaleX = width(viewport) / source.width
        val scaleY = height(viewport) / source.height
        if (kotlin.math.abs(scaleX - scaleY) > maxOf(1.0 / source.width, 1.0 / source.height)) return null
        return GesturePoint(
            (viewport.left + point.x * scaleX).coerceAtMost((viewport.right - 1).toDouble()),
            (viewport.top + point.y * scaleY).coerceAtMost((viewport.bottom - 1).toDouble()),
        )
    }

    internal fun gesturePoint(
        point: GesturePoint,
        space: CoordinateSpace,
        source: SourceGeometry,
        screen: ScreenIdentity,
    ): GesturePoint? {
        val display = screen.displayBounds ?: return null
        if (source.rotation != screen.rotation || source.displayId != 0 || screen.displayId != 0 ||
            source.width <= 0 || source.height <= 0
        ) return null
        val mapped = when (space) {
            CoordinateSpace.FULL_DISPLAY_PX -> capturedPoint(point, source, screen.rotation, screen.displayId, display)
            CoordinateSpace.CONTENT_NORMALIZED -> screen.contentBounds?.let { contentPoint(point, it) }
        }
        return mapped?.takeIf { it.inBounds(display) && it.inBounds(screen.bounds) }
    }

    private fun width(rect: UiBounds) = rect.right.toDouble() - rect.left
    private fun height(rect: UiBounds) = rect.bottom.toDouble() - rect.top
}

internal fun GesturePoint.inBounds(bounds: UiBounds): Boolean =
    x >= bounds.left && x < bounds.right && y >= bounds.top && y < bounds.bottom

internal fun UiBounds.hasArea(): Boolean = left < right && top < bottom

internal fun UiBounds.contains(other: UiBounds): Boolean =
    other.hasArea() && left <= other.left && top <= other.top &&
        right >= other.right && bottom >= other.bottom
