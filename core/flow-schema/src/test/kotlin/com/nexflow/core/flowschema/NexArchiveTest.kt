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
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** The one archive NexFlow still writes is the run diagnostic; flows are plain `.flow` files. */
class NexArchiveTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `diagnostic round trips and cleans its staging`() {
        val destination = temp.resolve("run.nexdiag.zip").toFile()
        val manifest = NexArchive.write(destination, NexArchiveKind.DIAGNOSTIC, diagnostic())
        val staging = temp.resolve("staging").toFile().apply { mkdir() }

        NexArchive.verify(destination, staging).use { verified ->
            assertFalse(verified.flow.enabled)
            assertEquals(manifest, verified.manifest)
            assertEquals(2, verified.flow.schemaVersion)
            assertEquals("""{"flow_revision":"x"}""", verified.file("run.json").readText())
        }
        assertEquals(emptyList<String>(), staging.list()?.toList())
    }

    @Test
    fun `a v1 flow is refused as the frozen flow`() {
        val flow = FlowSerializer.decode(flowFixture().readText()).getOrThrow()
        val v1 = flow.copy(schemaVersion = 1, requirements = null, execution = null, source = null,
            actions = emptyList())
        val frozen = temp.resolve("v1.json").toFile().apply { writeText(FlowSerializer.encode(v1)) }
        val destination = temp.resolve("v1.nexdiag.zip").toFile()

        assertThrows(UnsupportedFlowSchemaVersion::class.java) {
            NexArchive.write(destination, NexArchiveKind.DIAGNOSTIC, diagnostic(frozen))
            NexArchive.verify(destination, temp.toFile()).close()
        }
    }

    @Test
    fun `mismatched hash does not publish any staged payload`() {
        val original = temp.resolve("original.nexdiag.zip").toFile()
        NexArchive.write(original, NexArchiveKind.DIAGNOSTIC, diagnostic())
        val tampered = rewrite(original, "tampered.zip") { name, data ->
            if (name == "run.json") data[data.lastIndex] = ' '.code.toByte()
            data
        }
        val staging = temp.resolve("stage").toFile().apply { mkdir() }
        assertThrows(IllegalArgumentException::class.java) { NexArchive.verify(tampered, staging) }
        assertEquals(emptyList<String>(), staging.list()?.toList())
    }

    @Test
    fun `an archive of any other kind is refused`() {
        val original = temp.resolve("original.nexdiag.zip").toFile()
        NexArchive.write(original, NexArchiveKind.DIAGNOSTIC, diagnostic())
        for (retired in listOf("flowpack", "nexdemo")) {
            val renamed = rewrite(original, "$retired.zip") { name, data ->
                if (name == "manifest.json") String(data).replace("nexdiag", retired).toByteArray() else data
            }
            assertThrows(Exception::class.java, { NexArchive.verify(renamed, temp.toFile()) }, retired)
        }
    }

    @Test
    fun `writing an invalid bundle preserves a previously published destination`() {
        val destination = temp.resolve("existing.nexdiag.zip").toFile().apply { writeText("existing") }
        assertThrows(IllegalArgumentException::class.java) {
            NexArchive.write(destination, NexArchiveKind.DIAGNOSTIC,
                diagnostic() + ("screenshots/invalid.zip" to NexArchiveSource(flowFixture(), "image/png")))
        }
        assertEquals("existing", destination.readText())
    }

    @Test
    fun `screenshots must be real images`() {
        val image = temp.resolve("shot.png").toFile()
        ImageIO.write(BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", image)
        NexArchive.write(temp.resolve("ok.nexdiag.zip").toFile(), NexArchiveKind.DIAGNOSTIC,
            diagnostic() + ("screenshots/shot.png" to NexArchiveSource(image, "image/png")))

        val fake = temp.resolve("fake.png").toFile().apply { writeText("not an image") }
        assertThrows(IllegalArgumentException::class.java) {
            NexArchive.write(temp.resolve("bad.nexdiag.zip").toFile(), NexArchiveKind.DIAGNOSTIC,
                diagnostic() + ("screenshots/fake.png" to NexArchiveSource(fake, "image/png")))
        }
    }

    private fun diagnostic(flow: File = flowFixture()): Map<String, NexArchiveSource> {
        val run = temp.resolve("run.json").toFile().apply { writeText("""{"flow_revision":"x"}""") }
        val steps = temp.resolve("steps.jsonl").toFile().apply { writeText("""{"seq":1}""" + "\n") }
        return mapOf(
            "flow.json" to NexArchiveSource(flow, "application/json"),
            "run.json" to NexArchiveSource(run, "application/json"),
            "steps.jsonl" to NexArchiveSource(steps, "application/x-ndjson"),
        )
    }

    private fun rewrite(source: File, name: String, change: (String, ByteArray) -> ByteArray): File {
        val target = temp.resolve(name).toFile()
        ZipFile(source).use { input ->
            ZipOutputStream(target.outputStream()).use { output ->
                for (entry in input.entries().toList()) {
                    output.putNextEntry(ZipEntry(entry.name))
                    output.write(change(entry.name, input.getInputStream(entry).use { it.readBytes() }))
                    output.closeEntry()
                }
            }
        }
        return target
    }

    private fun flowFixture(): File = temp.resolve("flow.json").toFile().apply {
        checkNotNull(this@NexArchiveTest.javaClass.getResourceAsStream("/flows/v2-ui-tap-needs-binding.flow")).use { source ->
            outputStream().use { destination -> source.copyTo(destination) }
        }
    }
}
