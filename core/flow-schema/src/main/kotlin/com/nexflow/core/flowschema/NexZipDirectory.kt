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
package com.nexflow.core.flowschema

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The JDK ZipEntry API does not expose the Unix file type bits. Read the bounded central directory
 * before ZipFile is allowed to project its entries into private staging files.
 */
internal fun inspectNexZipDirectory(file: File): List<String> = RandomAccessFile(file, "r").use { zip ->
    require(zip.length() >= 22) { "Incomplete ZIP archive" }
    val tailSize = minOf(zip.length(), 65_557).toInt()
    val tailOffset = zip.length() - tailSize
    val tail = ByteBuffer.wrap(ByteArray(tailSize)).order(ByteOrder.LITTLE_ENDIAN)
    zip.seek(tailOffset)
    zip.readFully(tail.array())
    val end = (tailSize - 22 downTo 0).firstOrNull {
        tail.getInt(it) == 0x06054b50 && it + 22 + tail.ushort(it + 20) == tailSize
    } ?: throw IllegalArgumentException("Missing ZIP directory")
    val count = tail.ushort(end + 10)
    val centralSize = tail.uint(end + 12)
    val centralOffset = tail.uint(end + 16)
    require(tail.ushort(end + 4) == 0 && tail.ushort(end + 6) == 0 && tail.ushort(end + 8) == count) {
        "Split archives are unsupported"
    }
    require(count in 1..NexArchive.MAX_ENTRIES && centralOffset + centralSize == tailOffset + end) {
        "Invalid ZIP directory bounds"
    }

    zip.seek(centralOffset)
    val centralEnd = centralOffset + centralSize
    val header = ByteBuffer.wrap(ByteArray(46)).order(ByteOrder.LITTLE_ENDIAN)
    val paths = ArrayList<String>(count)
    repeat(count) {
        require(zip.filePointer + header.capacity() <= centralEnd) { "Truncated ZIP directory" }
        zip.readFully(header.array())
        val mode = (header.uint(38) ushr 16).toInt() and 0xf000
        val flags = header.ushort(8)
        val method = header.ushort(10)
        val nameLength = header.ushort(28)
        val skipLength = header.ushort(30) + header.ushort(32)
        val localOffset = header.uint(42)
        require(header.getInt(0) == 0x02014b50 && header.ushort(34) == 0 && localOffset < centralOffset) {
            "Invalid ZIP directory record"
        }
        require((mode == 0 || mode == 0x8000) && header.uint(38) and 0x10L == 0L) {
            "ZIP entry is not a regular file"
        }
        require(flags and 0x080e.inv() == 0 && (method == 0 || method == 8)) { "Unsupported ZIP flags or compression" }
        require(nameLength in 1..255 && zip.filePointer + nameLength + skipLength <= centralEnd) {
            "Invalid ZIP entry name"
        }
        val name = ByteArray(nameLength).also(zip::readFully)
        require(name.all { it.toInt() in 0x21..0x7e }) { "Invalid ZIP path encoding" }
        paths += name.toString(Charsets.US_ASCII).also(NexArchive::requirePath)
        zip.seek(zip.filePointer + skipLength)
    }
    require(zip.filePointer == centralEnd && paths.toSet().size == paths.size) { "Duplicate or invalid ZIP directory entries" }
    paths
}

private fun ByteBuffer.ushort(index: Int): Int = getShort(index).toInt() and 0xffff

private fun ByteBuffer.uint(index: Int): Long = getInt(index).toLong() and 0xffffffff
