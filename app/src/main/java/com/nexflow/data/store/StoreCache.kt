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
package com.nexflow.data.store

import java.io.File
import java.security.MessageDigest

/**
 * The last index that passed every check, kept on disk for offline browsing and for ETag
 * requests. Its `generated_at` is also the replay floor: an index older than it is refused.
 *
 * One folder per store address, so a debug build pointed at a test fork neither overwrites
 * the real store's floor nor trips over it.
 */
class StoreCache(root: File, baseUrl: String) {
    private val dir = File(root, sha256Hex(baseUrl.toByteArray()).take(16))
    private val index = File(dir, "index.json")
    private val signature = File(dir, "index.json.sig")
    private val etag = File(dir, "etag")
    private val generatedAt = File(dir, "generated_at")

    class Entry(val index: ByteArray, val signature: ByteArray, val etag: String?)

    fun read(): Entry? {
        if (!index.isFile || !signature.isFile) return null
        return Entry(index.readBytes(), signature.readBytes(), etag.takeIf { it.isFile }?.readText())
    }

    /** `generated_at` of the newest index accepted so far. */
    fun floor(): String? = generatedAt.takeIf { it.isFile }?.readText()

    fun write(entry: Entry, generatedAt: String) {
        dir.mkdirs()
        // Floor last: if the app dies part-way, the floor never runs ahead of what is cached.
        writeAtomically(index, entry.index)
        writeAtomically(signature, entry.signature)
        if (entry.etag != null) writeAtomically(etag, entry.etag.toByteArray()) else etag.delete()
        writeAtomically(this.generatedAt, generatedAt.toByteArray())
    }

    private fun writeAtomically(target: File, bytes: ByteArray) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
    }
}

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
