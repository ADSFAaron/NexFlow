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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.awt.image.BufferedImage
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class NexArchiveTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `flowpack round trips a disabled draft and cleans its staging`() {
        val source = flowFixture()
        val destination = temp.resolve("fixture.flowpack").toFile()
        val manifest = NexArchive.write(destination, NexArchiveKind.FLOW_PACK,
            mapOf("flow.json" to NexArchiveSource(source, "application/json")))
        val staging = temp.resolve("staging").toFile().apply { mkdir() }
        destination.inputStream().use { stream ->
            NexArchive.read(stream, staging).use { verified ->
                assertFalse(verified.flow!!.enabled)
                assertEquals(manifest, verified.manifest)
                assertEquals(source.readText(), verified.file("flow.json").readText())
            }
        }
        assertEquals(emptyList<String>(), staging.list()?.toList())
    }

    @Test
    fun `mismatched hash does not publish any staged payload`() {
        val original = temp.resolve("original.flowpack").toFile()
        val source = flowFixture()
        NexArchive.write(original, NexArchiveKind.FLOW_PACK, mapOf("flow.json" to NexArchiveSource(source, "application/json")))
        val tampered = temp.resolve("corrupt.flowpack").toFile()
        ZipFile(original).use { input ->
            ZipOutputStream(tampered.outputStream()).use { output ->
                for (entry in input.entries().toList()) {
                    output.putNextEntry(ZipEntry(entry.name))
                    val data = input.getInputStream(entry).use { it.readBytes() }
                    if (entry.name == "flow.json") data[data.lastIndex] = ' '.code.toByte()
                    output.write(data)
                    output.closeEntry()
                }
            }
        }
        val staging = temp.resolve("stage").toFile().apply { mkdir() }
        assertThrows(IllegalArgumentException::class.java) { NexArchive.verify(tampered, staging) }
        assertEquals(emptyList<String>(), staging.list()?.toList())
    }

    @Test
    fun `writing an invalid bundle preserves a previously published destination`() {
        val destination = temp.resolve("existing.flowpack").toFile().apply { writeText("existing") }
        val source = flowFixture()
        assertThrows(IllegalArgumentException::class.java) {
            NexArchive.write(destination, NexArchiveKind.FLOW_PACK, mapOf(
                "flow.json" to NexArchiveSource(source, "application/json"),
                "assets/invalid.zip" to NexArchiveSource(source, "image/png"),
            ))
        }
        assertEquals("existing", destination.readText())
    }

    @Test
    fun `demo bundle retains its distinct kind`() {
        val session = temp.resolve("session.json").toFile().apply { writeText("""{"session":"fixture"}""") }
        val events = temp.resolve("events.jsonl").toFile().apply { writeText("""{"type":"mark"}""" + "\n") }
        val bundle = temp.resolve("demo.nexdemo.zip").toFile()
        NexArchive.write(bundle, NexArchiveKind.DEMONSTRATION, mapOf(
            "session.json" to NexArchiveSource(session, "application/json"),
            "events.jsonl" to NexArchiveSource(events, "application/x-ndjson"),
        ))
        NexArchive.verify(bundle, temp.toFile()).use {
            assertEquals(NexArchiveKind.DEMONSTRATION, it.manifest.kind)
            assertEquals(null, it.flow)
        }
    }

    @Test
    fun `flowpack validates declared dimensions against the actual image`() {
        val image = temp.resolve("template.png").toFile()
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", image)
        val hash = MessageDigest.getInstance("SHA-256").digest(image.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        val asset = FlowAsset("template", "assets/template.png", "image/png", hash, 8, 8)
        val source = flowFixture()
        val flow = FlowSerializer.decodeForVersion(source.readText(), 2).getOrThrow()
        val destination = temp.resolve("asset.flowpack").toFile()

        fun pack(width: Int) {
            source.writeText(FlowSerializer.encode(flow.copy(assets = listOf(asset.copy(width = width)))))
            NexArchive.write(destination, NexArchiveKind.FLOW_PACK, mapOf(
                "flow.json" to NexArchiveSource(source, "application/json"),
                asset.path to NexArchiveSource(image, asset.mimeType),
            ))
        }
        pack(8)
        val verified = destination.readBytes()
        assertThrows(IllegalArgumentException::class.java) { pack(9) }
        assertEquals(verified.toList(), destination.readBytes().toList())
    }

    private fun flowFixture(): File = temp.resolve("flow.json").toFile().apply {
        checkNotNull(this@NexArchiveTest.javaClass.getResourceAsStream("/flows/v2-ui-tap-needs-binding.flow")).use { source ->
            outputStream().use { destination -> source.copyTo(destination) }
        }
    }
}
