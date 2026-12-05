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

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@Serializable
enum class NexArchiveKind {
    @SerialName("flowpack") FLOW_PACK,
    @SerialName("nexdemo") DEMONSTRATION,
    @SerialName("nexdiag") DIAGNOSTIC,
}

@Serializable
data class NexArchiveEntry(val path: String, val size: Long, val sha256: String, val mime: String)

@Serializable
data class NexArchiveManifest(
    val format: String,
    val version: Int,
    val kind: NexArchiveKind,
    @SerialName("flow_path") val flowPath: String? = null,
    val files: List<NexArchiveEntry>,
)

data class NexArchiveSource(val file: File, val mime: String)

/** Verified private staging files. Owners must close them after committing or rejecting the import. */
class VerifiedNexArchive internal constructor(
    private val staging: File,
    val manifest: NexArchiveManifest,
    val flow: FlowJson?,
) : Closeable {
    fun file(path: String): File {
        require(manifest.files.any { it.path == path }) { "Undeclared archive entry: $path" }
        return File(staging, path)
    }

    override fun close() {
        staging.deleteRecursively()
    }
}

/** One bounded, hash-checked container reader and writer shared by the app and the JVM tools. */
object NexArchive {
    private const val FORMAT = "nexflow"
    private const val VERSION = 1
    internal const val MAX_ENTRIES = 200
    const val MAX_UNCOMPRESSED_BYTES = 50L * 1024 * 1024
    const val MAX_ARCHIVE_BYTES = MAX_UNCOMPRESSED_BYTES + 1024 * 1024
    private const val MAX_JSON_BYTES = 2L * 1024 * 1024
    private const val MANIFEST = "manifest.json"
    private const val FLOW = "flow.json"
    private const val JSON = "application/json"
    private const val JSON_LINES = "application/x-ndjson"

    private val segment = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,127}")
    private val sha256 = Regex("[0-9a-f]{64}")
    private val images = setOf("image/png", "image/jpeg", "image/webp")

    /** The input is staged to a seekable private file so central directory flags can be audited. */
    fun read(input: InputStream, stagingParent: File): VerifiedNexArchive {
        require(stagingParent.isDirectory) { "Archive staging directory is unavailable" }
        val source = Files.createTempFile(stagingParent.toPath(), "payload-", ".zip").toFile()
        try {
            source.outputStream().buffered().use { stream -> copyBounded(input, stream, MAX_ARCHIVE_BYTES) }
            return verify(source, stagingParent)
        } finally {
            source.delete()
        }
    }

    fun verify(archive: File, stagingParent: File): VerifiedNexArchive {
        require(archive.length() in 1..MAX_ARCHIVE_BYTES) { "Archive size is outside the supported limit" }
        val directory = inspectNexZipDirectory(archive)
        val stage = Files.createTempDirectory(stagingParent.toPath(), "nexflow-").toFile()
        var success = false
        try {
            ZipFile(archive).use { zip ->
                val entries = zip.entries().toList()
                require(entries.map { it.name } == directory) { "Archive directory mismatch" }
                require(entries.count { it.name == MANIFEST } == 1) { "Archive must contain one manifest.json" }
                entries.forEach { entry ->
                    requirePath(entry.name)
                    require(entry.size in 0..MAX_UNCOMPRESSED_BYTES) { "Invalid entry size: ${entry.name}" }
                }
                require(entries.sumOf(ZipEntry::getSize) <= MAX_UNCOMPRESSED_BYTES) { "Archive uncompressed size exceeds 50 MiB" }

                val index = entries.associateBy { it.name }
                val manifestEntry = index.getValue(MANIFEST)
                require(manifestEntry.size <= MAX_JSON_BYTES) { "Manifest exceeds JSON size limit" }
                val manifestText = zip.getInputStream(manifestEntry).use(FlowSerializer::readDocument)
                FlowSerializer.checkDocumentBounds(manifestText)
                val manifestJson = Json.parseToJsonElement(manifestText)
                requireFlowJsonTypes(manifestJson, NexArchiveManifest.serializer().descriptor)
                val manifest = Json.decodeFromString<NexArchiveManifest>(manifestText)
                validateManifest(manifest)
                require(manifest.files.map { it.path }.toSet() == index.keys - MANIFEST) {
                    "Archive entries must be declared exactly once in the manifest"
                }
                val imageSizes = mutableMapOf<String, ArchiveImageBounds>()
                for (entry in manifest.files) {
                    val zipped = index.getValue(entry.path)
                    require(zipped.size == entry.size) { "Size does not match: ${entry.path}" }
                    val output = File(stage, entry.path)
                    check(output.parentFile?.let { it.isDirectory || it.mkdirs() } == true)
                    val digest = zip.getInputStream(zipped).use { stream ->
                        output.outputStream().buffered().use { copyBounded(stream, it, entry.size) }
                    }
                    require(digest.size == entry.size && digest.hash == entry.sha256) { "Hash does not match: ${entry.path}" }
                    if (entry.mime in images) imageSizes[entry.path] = checkedArchiveImage(output, entry.mime)
                    else validateTextPayload(output, entry.mime)
                }
                val flow = readDeclaredFlow(stage, manifest, imageSizes)
                success = true
                return VerifiedNexArchive(stage, manifest, flow)
            }
        } finally {
            if (!success) stage.deleteRecursively()
        }
    }

    /** Write and verify a temporary archive before atomically replacing the destination. */
    fun write(destination: File, kind: NexArchiveKind, sources: Map<String, NexArchiveSource>): NexArchiveManifest {
        require(sources.size < MAX_ENTRIES) { "Archive has too many files" }
        val parent = checkNotNull(destination.absoluteFile.parentFile)
        val temporary = Files.createTempFile(parent.toPath(), "nexflow-", ".zip").toFile()
        try {
            val files = sources.entries.sortedBy { it.key }.map { (path, source) ->
                requirePath(path)
                require(source.file.isFile && source.file.length() <= MAX_UNCOMPRESSED_BYTES) { "Invalid archive source: $path" }
                val digest = source.file.inputStream().buffered().use {
                    copyBounded(it, null, MAX_UNCOMPRESSED_BYTES)
                }
                NexArchiveEntry(path, digest.size, digest.hash, source.mime)
            }
            val manifest = NexArchiveManifest(FORMAT, VERSION, kind,
                flowPath = FLOW.takeIf { kind != NexArchiveKind.DEMONSTRATION }, files = files)
            validateManifest(manifest)
            ZipOutputStream(temporary.outputStream().buffered()).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST))
                zip.write(Json.encodeToString(NexArchiveManifest.serializer(), manifest).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                for (file in files) {
                    zip.putNextEntry(ZipEntry(file.path))
                    val digest = sources.getValue(file.path).file.inputStream().buffered().use { copyBounded(it, zip, file.size) }
                    require(digest.hash == file.sha256 && digest.size == file.size) { "Archive source changed: ${file.path}" }
                    zip.closeEntry()
                }
            }
            verify(temporary, parent).use { }
            Files.move(temporary.toPath(), destination.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return manifest
        } finally {
            temporary.delete()
        }
    }

    private fun validateManifest(manifest: NexArchiveManifest) {
        require(manifest.format == FORMAT && manifest.version == VERSION) { "Unsupported archive format or version" }
        val entries = manifest.files
        require(entries.size in 1 until MAX_ENTRIES) { "Invalid archive file count" }
        require(entries.distinctBy { it.path }.size == entries.size) { "Duplicate manifest entry" }
        require(entries.sumOf { it.size.coerceIn(0, MAX_UNCOMPRESSED_BYTES + 1) } <= MAX_UNCOMPRESSED_BYTES) {
            "Archive uncompressed size exceeds 50 MiB"
        }
        entries.forEach {
            requirePath(it.path)
            require(it.path != MANIFEST && it.size in 0..MAX_UNCOMPRESSED_BYTES && sha256.matches(it.sha256)) {
                "Invalid manifest entry: ${it.path}"
            }
            require(allowedFile(manifest.kind, it)) { "Unexpected file in ${manifest.kind}: ${it.path}" }
            if (it.mime == JSON) require(it.size <= MAX_JSON_BYTES) { "JSON exceeds size limit: ${it.path}" }
        }
        val paths = entries.map { it.path }.toSet()
        val required = when (manifest.kind) {
            NexArchiveKind.FLOW_PACK -> setOf(FLOW)
            NexArchiveKind.DEMONSTRATION -> setOf("session.json", "events.jsonl")
            NexArchiveKind.DIAGNOSTIC -> setOf(FLOW, "run.json", "steps.jsonl")
        }
        require(paths.containsAll(required)) { "Archive is missing required entries" }
        require(manifest.flowPath == FLOW.takeIf { it in required }) { "Invalid flow_path" }
    }

    private fun allowedFile(kind: NexArchiveKind, file: NexArchiveEntry): Boolean {
        val path = file.path
        val mime = file.mime
        if (path in setOf(FLOW, "run.json", "session.json")) {
            return mime == JSON && when (kind) {
                NexArchiveKind.FLOW_PACK -> path == FLOW
                NexArchiveKind.DEMONSTRATION -> path == "session.json"
                NexArchiveKind.DIAGNOSTIC -> path != "session.json"
            }
        }
        return when (kind) {
            NexArchiveKind.FLOW_PACK -> path.startsWith("assets/") && path.count { it == '/' } == 1 && mime in images
            NexArchiveKind.DEMONSTRATION ->
                path == "events.jsonl" && mime == JSON_LINES || path.startsWith("snapshots/") && mime in images
            NexArchiveKind.DIAGNOSTIC ->
                path == "steps.jsonl" && mime == JSON_LINES || path.startsWith("screenshots/") && mime in images ||
                    path.startsWith("nodes/") && mime == JSON
        }
    }

    private fun readDeclaredFlow(
        stage: File,
        manifest: NexArchiveManifest,
        imageSizes: Map<String, ArchiveImageBounds>,
    ): FlowJson? {
        val path = manifest.flowPath ?: return null
        val text = File(stage, path).inputStream().use(FlowSerializer::readDocument)
        val flow = FlowSerializer.decodeForVersion(text, expectedVersion = 2).getOrThrow()
        val errors = FlowSchemaValidator.validate(flow, expectedVersion = 2).filter(ValidationError::isError)
        require(errors.isEmpty()) { errors.joinToString("\n") { "${it.field}: ${it.message}" } }
        if (manifest.kind != NexArchiveKind.FLOW_PACK) return flow

        val files = manifest.files.filter { it.path != FLOW }.associateBy { it.path }
        val assets = flow.assets.orEmpty()
        require(files.keys == assets.map { it.path }.toSet()) { "Assets differ from the flow declaration" }
        for (asset in assets) {
            val file = files.getValue(asset.path)
            require(file.sha256 == asset.sha256 && file.mime == asset.mimeType &&
                imageSizes[asset.path] == ArchiveImageBounds(asset.width, asset.height)
            ) { "Asset metadata does not match: ${asset.id}" }
        }
        return flow
    }

    internal fun requirePath(path: String) {
        require(path.length <= 255 && path.split('/').all(segment::matches) &&
            !path.lowercase().endsWith(".zip") && !path.lowercase().endsWith(".flowpack")
        ) { "Invalid archive path: $path" }
    }

    private fun validateTextPayload(file: File, mime: String) {
        if (mime == JSON) {
            val text = file.inputStream().use(FlowSerializer::readDocument)
            FlowSerializer.checkDocumentBounds(text)
            require(Json.parseToJsonElement(text) is JsonObject) { "JSON entry must be an object: ${file.name}" }
        } else {
            val line = ByteArrayOutputStream()
            fun checkLine() {
                val bytes = line.toByteArray()
                line.reset()
                val text = bytes.inputStream().use(FlowSerializer::readDocument)
                if (text.isBlank()) return
                FlowSerializer.checkDocumentBounds(text)
                require(Json.parseToJsonElement(text) is JsonObject) { "JSONL entry must contain objects: ${file.name}" }
            }
            file.inputStream().buffered().use { input ->
                while (true) {
                    val next = input.read()
                    if (next < 0 || next == '\n'.code) {
                        checkLine()
                        if (next < 0) break
                    } else {
                        require(line.size() < MAX_JSON_BYTES) { "JSONL record exceeds 2 MiB" }
                        line.write(next)
                    }
                }
            }
        }
    }

    private data class Digest(val size: Long, val hash: String)

    private fun copyBounded(input: InputStream, output: OutputStream?, limit: Long): Digest {
        val hash = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(bytes, 0, minOf(bytes.size.toLong(), limit - total + 1).toInt())
            if (count < 0) break
            total += count
            require(total <= limit) { "Archive stream exceeds its size limit" }
            hash.update(bytes, 0, count)
            output?.write(bytes, 0, count)
        }
        return Digest(total, hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) })
    }
}
