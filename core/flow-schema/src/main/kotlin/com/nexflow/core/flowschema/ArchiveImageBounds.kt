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

import java.io.DataInputStream
import java.io.EOFException
import java.io.File

internal data class ArchiveImageBounds(val width: Int, val height: Int)

internal fun checkedArchiveImage(file: File, mime: String): ArchiveImageBounds {
    val size = try {
        DataInputStream(file.inputStream().buffered()).use { input ->
            when (mime) {
                "image/png" -> input.pngBounds()
                "image/jpeg" -> input.jpegBounds()
                "image/webp" -> input.webpBounds(file.length())
                else -> null
            }
        }
    } catch (_: EOFException) {
        null
    }
    require(size != null && size.width > 0 && size.height > 0 && size.width.toLong() * size.height <= 16_000_000) {
        "Invalid or oversized image: ${file.name}"
    }
    return size
}

private fun DataInputStream.pngBounds(): ArchiveImageBounds? {
    if (readLong() != 0x89504e470d0a1a0aUL.toLong() || readInt() != 13 || readInt() != 0x49484452) return null
    return ArchiveImageBounds(readInt(), readInt())
}

private val JPEG_FRAME_HEADERS = setOf(0xc0, 0xc1, 0xc2, 0xc3, 0xc5, 0xc6, 0xc7, 0xc9, 0xca, 0xcb, 0xcd, 0xce, 0xcf)

private fun DataInputStream.jpegBounds(): ArchiveImageBounds? {
    if (readUnsignedShort() != 0xffd8) return null
    while (readUnsignedByte() == 0xff) {
        var marker = readUnsignedByte()
        while (marker == 0xff) marker = readUnsignedByte()
        if (marker == 0 || marker in 0xd0..0xda) return null
        val length = readUnsignedShort()
        if (length < 2) return null
        if (marker in JPEG_FRAME_HEADERS) {
            if (length < 8) return null
            readUnsignedByte() // sample precision
            val height = readUnsignedShort()
            return ArchiveImageBounds(readUnsignedShort(), height)
        }
        if (skipBytes(length - 2) != length - 2) return null
    }
    return null
}

private fun DataInputStream.webpBounds(fileSize: Long): ArchiveImageBounds? {
    if (readInt() != 0x52494646 || readLittle(4) != fileSize - 8 || readInt() != 0x57454250) return null
    val kind = readInt()
    val length = readLittle(4)
    if (length > fileSize - 20) return null
    return when (kind) {
        0x56503858 -> {
            if (length != 10L) return null
            val flags = readUnsignedByte()
            if (flags and 0x02 != 0 || readLittle(3) != 0L) return null // still images only
            ArchiveImageBounds(readLittle(3).toInt() + 1, readLittle(3).toInt() + 1)
        }
        0x5650384c -> {
            if (length < 5 || readUnsignedByte() != 0x2f) return null
            val bits = readLittle(4)
            if (bits ushr 29 != 0L) return null
            ArchiveImageBounds((bits.toInt() and 0x3fff) + 1, ((bits ushr 14).toInt() and 0x3fff) + 1)
        }
        0x56503820 -> {
            if (length < 10 || readLittle(3) and 1L != 0L || readLittle(3) != 0x2a019dL) return null
            ArchiveImageBounds(readLittle(2).toInt() and 0x3fff, readLittle(2).toInt() and 0x3fff)
        }
        else -> null
    }
}

private fun DataInputStream.readLittle(bytes: Int): Long {
    var value = 0L
    repeat(bytes) { shift -> value = value or (readUnsignedByte().toLong() shl (shift * 8)) }
    return value
}
