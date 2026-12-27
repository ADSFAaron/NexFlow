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

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject

/**
 * The private, temporary folder the pictures a flow works on live in. A picture variable is a path
 * into it, and nothing outside it is readable through one: a flow from someone else must not be
 * able to point the image steps at the app's own files and put them in the gallery.
 *
 * A run's files are deleted when it ends ([release]); [sweep] catches what a dead process left.
 */
class FlowImages @Inject constructor(
    @param:ApplicationContext private val context: Context,
) {
    private val folder: File get() = File(context.cacheDir, "flow_images").apply { mkdirs() }

    /**
     * Copies the picture another app shared, while the permission to read it still holds.
     *
     * @return null when it may not or cannot be read, or is larger than [maxBytes].
     */
    fun import(uri: Uri, maxBytes: Long = MAX_BYTES): File? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT || isOwn(uri)) return null
        val target = File(folder, "in-${UUID.randomUUID()}")
        var complete = false
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) {
                            complete = total > 0
                            break
                        }
                        total += read
                        if (total > maxBytes) break
                        output.write(buffer, 0, read)
                    }
                }
            }
            target.takeIf { complete }
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // SecurityException, or whatever the other app's provider throws.
            null
        } finally {
            if (!complete) target.delete()
        }
    }

    /** Our own providers would hand our private files back to whoever names them. */
    private fun isOwn(uri: Uri): Boolean {
        // "10@authority" addresses the same provider for another user profile.
        val authority = uri.encodedAuthority?.substringAfterLast('@') ?: return true
        return authority.startsWith(context.packageName) ||
            context.packageManager.resolveContentProvider(authority, 0)?.packageName == context.packageName
    }

    /** Where a step of the run [runId] writes its result. */
    fun newFile(runId: String): File = File(folder, "$runId-${UUID.randomUUID()}.png")

    /** The picture at [path], or null when there is none or it is not one of ours. */
    fun resolve(path: String): File? {
        if (path.isBlank()) return null
        val file = File(path)
        return try {
            val canonical = file.canonicalFile
            canonical.takeIf { it.parentFile == folder.canonicalFile && it.isFile }
        } catch (_: IOException) {
            null
        }
    }

    /** Deletes what the run [runId] wrote, and the picture it was started with. */
    fun release(runId: String, startedWith: String?) {
        folder.listFiles()?.filter { it.name.startsWith("$runId-") }?.forEach { it.delete() }
        startedWith?.let(::resolve)?.delete()
    }

    fun sweep(olderThanMs: Long = DAY_MS, now: Long = System.currentTimeMillis()) {
        folder.listFiles()?.filter { now - it.lastModified() > olderThanMs }?.forEach { it.delete() }
    }

    companion object {
        const val MAX_BYTES = 50L * 1024 * 1024
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
