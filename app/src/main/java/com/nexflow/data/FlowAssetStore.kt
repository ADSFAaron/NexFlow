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
package com.nexflow.data

import android.content.Context
import android.graphics.BitmapFactory
import androidx.room.withTransaction
import com.nexflow.core.flowschema.FlowAsset
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.NexArchive
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.core.flowschema.NexArchiveSource
import com.nexflow.core.flowschema.VerifiedNexArchive
import com.nexflow.data.local.NexFlowDatabase
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.inject.Inject
import javax.inject.Singleton

/** Material verified by the container reader is stored once under its immutable content hash. */
@Singleton
class FlowAssetStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val db: NexFlowDatabase,
) {
    private val startup = Mutex()
    private var reconciled = false

    internal suspend fun open(input: InputStream): VerifiedNexArchive {
        reconcile()
        return NexArchive.read(input, directory(context.cacheDir, "flow_imports"))
    }

    // Do this once per process, before imports and deletions. Orphaned blobs stay available to
    // the editor's Undo action for the current session.
    internal suspend fun reconcile() = withContext(Dispatchers.IO) {
        startup.withLock {
            if (reconciled) return@withLock
            db.withTransaction {
                val candidates = File(context.filesDir, "flow_assets").list()?.toSet().orEmpty()
                removeUnreferenced(candidates)
            }
            File(context.cacheDir, "flow_imports").listFiles()?.forEach {
                if (it.name.startsWith("nexflow-") || it.name.startsWith("payload-")) it.deleteRecursively()
            }
            reconciled = true
        }
    }

    internal fun file(asset: FlowAsset): File? =
        blob(asset.sha256).takeIf { it.isFile }

    internal fun requireAvailable(assets: List<FlowAsset>) {
        for (asset in assets) {
            require(file(asset) != null) { "Missing asset ${asset.id}" }
        }
    }

    internal suspend fun <T> importPack(archive: VerifiedNexArchive, persistFlow: suspend () -> T): T =
        withContext(Dispatchers.IO) {
            require(archive.manifest.kind == NexArchiveKind.FLOW_PACK) { "Expected a flowpack manifest" }
            val assets = checkNotNull(archive.flow).assets.orEmpty()
            val files = assets.associateWith { asset ->
                archive.file(asset.path).also { validateAndroidImage(it, asset) }
            }
            val installed = mutableSetOf<String>()
            try {
                db.withTransaction {
                    directory(context.filesDir, "flow_assets")
                    for ((asset, staged) in files) {
                        currentCoroutineContext().ensureActive()
                        val target = blob(asset.sha256)
                        if (target.exists()) {
                            require(target.isFile && target.length() == staged.length()) { "Stored asset is damaged: ${asset.id}" }
                        } else {
                            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
                            installed += asset.sha256
                        }
                    }
                    persistFlow()
                }
            } catch (error: Exception) {
                withContext(NonCancellable) {
                    try {
                        db.withTransaction { removeUnreferenced(installed) }
                    } catch (cleanupError: Exception) {
                        error.addSuppressed(cleanupError)
                    }
                }
                throw error
            }
        }

    internal fun writePack(destination: File, document: FlowJson) {
        val root = checkNotNull(destination.parentFile)
        val source = Files.createTempFile(root.toPath(), "flow-", ".json").toFile()
        try {
            source.writeText(FlowSerializer.encode(document))
            val files = buildMap {
                put("flow.json", NexArchiveSource(source, "application/json"))
                document.assets.orEmpty().forEach { asset ->
                    val image = requireNotNull(file(asset)) { "Missing asset ${asset.id}" }
                    put(asset.path, NexArchiveSource(image, asset.mimeType))
                }
            }
            NexArchive.write(destination, NexArchiveKind.FLOW_PACK, files)
        } finally {
            source.delete()
        }
    }

    private suspend fun removeUnreferenced(candidates: Set<String>) {
        if (candidates.isEmpty()) return
        val used = mutableSetOf<String>()
        for (json in db.flowDao().assetMetadata()) {
            // A row from a newer build could still own files. Skip cleanup until it can be read.
            used += assetHashes(json) ?: return
        }
        (candidates - used).filter(SHA256::matches).forEach { blob(it).delete() }
    }

    private fun assetHashes(metadata: String): Set<String>? =
        runCatching { Json.decodeFromString<FlowMetadata>(metadata).assets.mapTo(mutableSetOf(), FlowAsset::sha256) }.getOrNull()

    private fun blob(hash: String): File {
        require(SHA256.matches(hash)) { "Invalid asset hash" }
        return File(File(context.filesDir, "flow_assets"), hash)
    }

    private fun validateAndroidImage(file: File, asset: FlowAsset) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        require(bounds.outWidth == asset.width && bounds.outHeight == asset.height && bounds.outMimeType == asset.mimeType) {
            "Android cannot read asset ${asset.id}"
        }
    }

    private fun directory(parent: File, name: String): File = File(parent, name).also {
        if (!it.isDirectory) it.mkdirs()
        check(it.isDirectory) { "Could not open private asset storage" }
    }

    private companion object {
        val SHA256 = Regex("[a-f0-9]{64}")
    }
}
