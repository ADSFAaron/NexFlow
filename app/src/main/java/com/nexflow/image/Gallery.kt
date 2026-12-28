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

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Writes [bitmap] into the gallery under [folder]. The entry stays hidden until it is complete, and
 * is removed if it cannot be.
 */
suspend fun saveToGallery(
    context: Context,
    bitmap: Bitmap,
    folder: String,
    format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG,
    quality: Int = 100,
): Boolean = withContext(Dispatchers.IO) {
    val (extension, mimeType) = when (format) {
        Bitmap.CompressFormat.PNG -> "png" to "image/png"
        Bitmap.CompressFormat.JPEG -> "jpg" to "image/jpeg"
        else -> "webp" to "image/webp"
    }
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "NexFlow_${System.currentTimeMillis()}.$extension")
        put(MediaStore.Images.Media.MIME_TYPE, mimeType)
        put(MediaStore.Images.Media.RELATIVE_PATH, folder)
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }

    val uri = try {
        resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
    } catch (_: SecurityException) {
        null
    } ?: return@withContext false
    var committed = false
    try {
        val written = resolver.openOutputStream(uri)?.use { bitmap.compress(format, quality, it) } == true
        if (!written) return@withContext false
        ensureActive()
        val publish = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        committed = resolver.update(uri, publish, null, null) == 1
        committed
    } catch (_: IOException) {
        false
    } catch (_: SecurityException) {
        false
    } finally {
        if (!committed) runCatching { resolver.delete(uri, null, null) }
    }
}
