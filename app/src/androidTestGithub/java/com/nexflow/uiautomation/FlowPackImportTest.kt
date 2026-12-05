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
package com.nexflow.uiautomation

import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.FlowAsset
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.GlobalVariableJson
import com.nexflow.core.flowschema.NexArchive
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.core.flowschema.NexArchiveSource
import com.nexflow.data.FLOW_PACK_MIME
import com.nexflow.data.FlowAssetStore
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.toDomain
import com.nexflow.data.toFlowJson
import com.nexflow.ui.flowimport.ImportViewModel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

@RunWith(AndroidJUnit4::class)
class FlowPackImportTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun reimportSharesAssetsAndDeleteCanBeUndoneBeforeRestart() = runBlocking {
        withFixture { fixture, store, db ->
            val repo = repository(db, store)
            val importer = ImportViewModel(repo, GlobalVariableRepositoryImpl(db.globalVariableDao()), 2, assetStore = store)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", fixture.pack)
            val resolver = context.contentResolver
            importer.importDocument(resolver, uri)
            val first = withTimeout(10_000) { importer.result.filterNotNull().first() }
            assertEquals(first.toString(), 1, first.imported)
            val original = checkNotNull(repo.getById(fixture.id))
            assertFalse(original.enabled)

            importer.clearResult()
            importer.importDocument(resolver, uri)
            val next = withTimeout(10_000) { importer.result.filterNotNull().first() }
            assertEquals(next.toString(), 1, next.imported)
            val copy = repo.observeAll().first().single { it.id != fixture.id }
            assertFalse(copy.enabled)
            assertTrue(fixture.pack.delete())
            assertNotNull(store.file(fixture.asset))
            val exported = File(fixture.pack.parentFile, "exported.flowpack")
            store.writePack(exported, copy.toFlowJson())
            exported.inputStream().use { input ->
                store.open(input).use { verified ->
                    assertEquals(copy.id, verified.flow?.id)
                    assertEquals(listOf(fixture.asset), verified.flow?.assets)
                }
            }

            repo.delete(fixture.id)
            assertNotNull(store.file(fixture.asset))
            assertEquals(listOf(fixture.asset), repo.getById(copy.id)?.metadata?.assets)
            repo.delete(copy.id)
            assertNotNull(store.file(fixture.asset))
            repo.save(copy)
            assertNotNull(repo.getById(copy.id))

            repo.delete(copy.id)
            fixture.reopenStore().reconcile()
            assertNull(store.file(fixture.asset))
        }
    }

    @Test
    fun failedCommitRollsBackFlowAndPrivateAssets() = runBlocking {
        withFixture { fixture, store, db ->
            fixture.pack.inputStream().use { stream ->
                store.open(stream).use { archive ->
                    val flow = checkNotNull(archive.flow).toDomain()
                    val repo = repository(db, store)
                    val globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
                    val failure = runCatching {
                        store.importPack(archive) {
                            globals.save(GlobalVariable("fixture_counter", VariableType.INTEGER, "0", "0"))
                            repo.save(flow)
                            throw IOException("fixture failed before commit")
                        }
                    }.exceptionOrNull()
                    assertTrue(failure is IOException)
                    assertNull(repo.getById(fixture.id))
                    assertTrue(globals.currentValues().isEmpty())
                    assertNull(store.file(fixture.asset))
                }
            }
        }
    }

    @Test
    fun debugManifestAcceptsFlowpackOpenAndSend() {
        for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) {
            val targets = context.packageManager.queryIntentActivities(
                Intent(action).setPackage(context.packageName).setType(FLOW_PACK_MIME),
                PackageManager.MATCH_DEFAULT_ONLY,
            )
            assertTrue(targets.any { it.activityInfo.name == "com.nexflow.MainActivity" })
        }
    }

    private fun repository(db: NexFlowDatabase, store: FlowAssetStore) = FlowRepositoryImpl(
        db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), formatVersion = 2, assetStore = store,
    )

    private suspend fun withFixture(
        exercise: suspend (Fixture, FlowAssetStore, NexFlowDatabase) -> Unit,
    ) {
        val exportDir = File(context.cacheDir, "flow_exports").apply { mkdirs() }
        val temp = Files.createTempDirectory(exportDir.toPath(), "test-pack-").toFile()
        val files = File(temp, "private").apply { mkdir() }
        val cache = File(temp, "cache").apply { mkdir() }
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = cache
        }
        val db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).build()
        try {
            val reopen = { FlowAssetStore(isolated, db) }
            exercise(createPack(temp, reopen), reopen(), db)
        } finally {
            db.close()
            temp.deleteRecursively()
        }
    }

    private fun createPack(temp: File, reopenStore: () -> FlowAssetStore): Fixture {
        val png = File(temp, "example.png")
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.GREEN)
            png.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            bitmap.recycle()
        }
        val hash = MessageDigest.getInstance("SHA-256").digest(png.readBytes())
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val asset = FlowAsset("green-square", "assets/example.png", "image/png", hash, 8, 8)
        val json = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
            .use(FlowSerializer::readDocument)
        val flow = FlowSerializer.decodeForVersion(json, 2).getOrThrow().copy(
            enabled = true,
            assets = listOf(asset),
            globalVariables = listOf(GlobalVariableJson("fixture_counter", "INTEGER", "0")),
        )
        val document = File(temp, "flow.json").apply { writeText(FlowSerializer.encode(flow)) }
        val pack = File(temp, "fixture.flowpack")
        NexArchive.write(pack, NexArchiveKind.FLOW_PACK, mapOf(
            "flow.json" to NexArchiveSource(document, "application/json"),
            asset.path to NexArchiveSource(png, asset.mimeType),
        ))
        return Fixture(flow.id, pack, asset, reopenStore)
    }

    private data class Fixture(val id: String, val pack: File, val asset: FlowAsset, val reopenStore: () -> FlowAssetStore)
}
