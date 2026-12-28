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
package com.nexflow.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import androidx.core.graphics.createBitmap
import androidx.core.graphics.scale
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The bitmap work behind the image steps. Every function returns its input when there is nothing to do. */
object ImageOps {

    /** Longest edge ever decoded: a 4096 square is 64 MB, a 200 MP photo would be 800 MB. */
    const val MAX_EDGE = 4096

    enum class Position { TOP_LEFT, TOP_RIGHT, CENTER, BOTTOM_LEFT, BOTTOM_RIGHT }

    /**
     * Decodes upright ([ImageDecoder] applies the EXIF orientation), shrunk to [maxEdge] if it is
     * larger. An animation gives its first frame.
     *
     * @throws java.io.IOException when [file] is not a picture.
     */
    fun decode(file: File, maxEdge: Int = MAX_EDGE): Bitmap =
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
            // The default may be a hardware bitmap, which cannot be drawn on or read.
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val (width, height) = fit(info.size.width, info.size.height, maxEdge)
            decoder.setTargetSize(width, height)
        }

    /** [width] × [height] shrunk so that neither exceeds [maxEdge]; never enlarged. */
    fun fit(width: Int, height: Int, maxEdge: Int): Pair<Int, Int> {
        val longest = max(width, height)
        if (longest <= maxEdge) return width to height
        val factor = maxEdge.toDouble() / longest
        return max(1, (width * factor).roundToInt()) to max(1, (height * factor).roundToInt())
    }

    fun rotate(source: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return source
        val matrix = Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** The largest [ratioWidth]:[ratioHeight] rectangle in the middle of [source]. */
    fun crop(source: Bitmap, ratioWidth: Int, ratioHeight: Int): Bitmap {
        require(ratioWidth > 0 && ratioHeight > 0)
        val wanted = ratioWidth.toDouble() / ratioHeight
        var width = source.width
        var height = source.height
        if (width.toDouble() / height > wanted) {
            width = max(1, (height * wanted).roundToInt())
        } else {
            height = max(1, (width / wanted).roundToInt())
        }
        if (width == source.width && height == source.height) return source
        return Bitmap.createBitmap(source, (source.width - width) / 2, (source.height - height) / 2, width, height)
    }

    fun shrink(source: Bitmap, maxEdge: Int): Bitmap {
        val (width, height) = fit(source.width, source.height, maxEdge)
        return if (width == source.width && height == source.height) source else source.scale(width, height)
    }

    /**
     * Draws [text] over a copy of [source]: white with a dark shadow, so it shows on any picture.
     *
     * @param sizePercent letter height as a percentage of the shorter edge; reduced if the text
     *   would otherwise not fit.
     */
    fun watermark(source: Bitmap, text: String, position: Position, sizePercent: Int): Bitmap {
        val lines = text.lines().filter { it.isNotBlank() }
        if (lines.isEmpty()) return source
        val result = createBitmap(source.width, source.height)
        val canvas = Canvas(result)
        canvas.drawBitmap(source, 0f, 0f, null)

        val shortest = min(source.width, source.height)
        val margin = shortest * 0.03f
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = shortest * sizePercent.coerceIn(1, 30) / 100f
        }
        val widest = lines.maxOf(paint::measureText)
        val tallest = paint.fontSpacing * lines.size
        val factor = min(
            1f,
            min((source.width - 2 * margin) / widest, (source.height - 2 * margin) / tallest),
        )
        paint.textSize *= factor
        paint.setShadowLayer(paint.textSize / 8, 0f, paint.textSize / 16, Color.argb(200, 0, 0, 0))

        val height = paint.fontSpacing * lines.size
        val top = when (position) {
            Position.TOP_LEFT, Position.TOP_RIGHT -> margin
            Position.CENTER -> (source.height - height) / 2
            Position.BOTTOM_LEFT, Position.BOTTOM_RIGHT -> source.height - margin - height
        }
        val (x, align) = when (position) {
            Position.TOP_LEFT, Position.BOTTOM_LEFT -> margin to Paint.Align.LEFT
            Position.CENTER -> source.width / 2f to Paint.Align.CENTER
            Position.TOP_RIGHT, Position.BOTTOM_RIGHT -> source.width - margin to Paint.Align.RIGHT
        }
        paint.textAlign = align
        lines.forEachIndexed { i, line ->
            canvas.drawText(line, x, top - paint.fontMetrics.ascent + i * paint.fontSpacing, paint)
        }
        return result
    }
}
