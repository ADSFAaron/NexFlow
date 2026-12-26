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

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.BuildConfig
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.FlowExportDocument
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.toDomain
import com.nexflow.data.toFlowJson
import com.nexflow.testing.decodeV1
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * A store flow whose steps look for a text only the installer knows, through the real Room store.
 * The answer sits deep inside several steps, and it has to count as an answer everywhere: when it
 * is written, when it is changed, updated, restored and hidden.
 */
@RunWith(AndroidJUnit4::class)
class StoreScreenFlowTest {
    private lateinit var db: NexFlowDatabase
    private lateinit var installer: StoreInstaller
    private lateinit var updater: StoreUpdater
    private lateinit var flows: FlowRepositoryImpl

    @Before
    fun setUp() {
        // The Play build refuses these flows altogether; which build runs them is tested elsewhere.
        assumeTrue(BuildConfig.FLAVOR == "github")
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).allowMainThreadQueries().build()
        flows = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
        val globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
        installer = StoreInstaller(flows, globals, db.storeInstallDao())
        updater = StoreUpdater(flows, globals, db.storeInstallDao())
    }

    @After
    fun tearDown() {
        if (::db.isInitialized) db.close()
    }

    private fun meta(version: Int, secret: Boolean = false, optional: Boolean = false) = StoreMeta(
        slug = "share-wifi",
        version = version,
        languages = mapOf("zh-TW" to StoreMeta.Text("分享 Wi‑Fi")),
        setup = listOf(SetupField("network", SetupField.Target.screenText("network"), mapOf("zh-TW" to "Wi‑Fi 名稱"), secret, optional)),
        testedOn = StoreMeta.TestedOn("zh-TW"),
    )

    /** The recorded example, with the network's name left for the installer. */
    private val store: FlowJson = ScreenTexts.replace(
        FlowSerializer.decode(File("../docs/ui-automation/examples/wifi-share.recorded.flow").readText()).getOrThrow(),
        mapOf("HomeWiFi" to ScreenTexts.placeholder("network")),
    )
    private val places = ScreenTexts.uses(store).count { ScreenTexts.placeholderId(it.value) == "network" }

    private suspend fun install(name: String = "Cafe", meta: StoreMeta = meta(1)): String {
        val result = installer.install(meta, store, mapOf("network" to name))
        assertTrue("refused: $result", result is StoreInstaller.Result.Installed)
        return (result as StoreInstaller.Result.Installed).flowId
    }

    private suspend fun stored(id: String): FlowJson = flows.getById(id)!!.toFlowJson()
    private suspend fun textsOf(id: String): List<String> = ScreenTexts.uses(stored(id)).map { it.value }

    private suspend fun edit(id: String, change: (FlowJson) -> FlowJson) {
        val edited = change(stored(id)).toDomain(forceDisabled = false)
        flows.updateExisting(id) { it.copy(actions = edited.actions) }
    }

    @Test
    fun `one answer is written everywhere its placeholder was, trimmed`() = runBlocking {
        val id = install("  Cafe  ")

        assertTrue("the example uses the name more than once", places > 1)
        assertEquals(places, textsOf(id).count { it == "Cafe" })
        assertTrue(textsOf(id).none { "{{" in it })
        assertFalse(flows.getById(id)!!.enabled)
    }

    @Test
    fun `it is asked for even when marked optional, and a placeholder nobody is asked for is refused`() = runBlocking {
        val missing = StoreInstaller.Result.Refused(StoreInstallError.MissingSetup(listOf("network")))

        assertEquals(missing, installer.install(meta(1, optional = true), store, emptyMap()))
        assertEquals(missing, installer.install(meta(1).copy(setup = emptyList()), store, emptyMap()))
        assertTrue(db.storeInstallDao().findBySlug("share-wifi").isEmpty())
    }

    @Test
    fun `another answer is not an edit, another step target is`() = runBlocking {
        val id = install()
        assertEquals(false, updater.isModified(id))

        edit(id) { ScreenTexts.replace(it, mapOf("Cafe" to "Library")) }
        assertEquals(false, updater.isModified(id))

        edit(id) { ScreenTexts.replace(it, mapOf("分享" to "忘記")) }
        assertEquals(true, updater.isModified(id))
    }

    @Test
    fun `an update that changes nothing keeps the flow on, one that taps elsewhere switches it off`() = runBlocking {
        val id = install()
        flows.setEnabled(id, true)

        assertEquals(StoreUpdater.UpdateResult.Updated(id, disabledForChange = false), updater.update(id, meta(2), store))
        assertEquals(places, textsOf(id).count { it == "Cafe" })

        val elsewhere = ScreenTexts.replace(store, mapOf("分享" to "忘記"))
        assertEquals(StoreUpdater.UpdateResult.Updated(id, disabledForChange = true), updater.update(id, meta(3), elsewhere))
        assertTrue("忘記" in textsOf(id))
        assertEquals("the next update must see this one as unmodified", false, updater.isModified(id))
    }

    @Test
    fun `an answer changed in the flow since survives the update, and the record follows`() = runBlocking {
        val id = install()
        edit(id) { ScreenTexts.replace(it, mapOf("Cafe" to "Library")) }

        assertTrue(updater.update(id, meta(2), store) is StoreUpdater.UpdateResult.Updated)

        assertEquals(places, textsOf(id).count { it == "Library" })
        assertEquals(mapOf("network" to "Library"), StoreUpdater.setupValuesOf(db.storeInstallDao().find(id)!!))
    }

    @Test
    fun `an answer changed in only one place is an edit, so the update asks`() = runBlocking {
        val id = install()
        val one = ScreenTexts.uses(stored(id)).first { it.value == "Cafe" }
        edit(id) { ScreenTexts.blank(it, setOf(one.action to one.pointer)) }
        assertEquals(StoreUpdater.UpdateResult.Modified, updater.update(id, meta(2), store))
        assertEquals("nothing was written", places - 1, textsOf(id).count { it == "Cafe" })
    }

    @Test
    fun `restore brings back the old steps with the answer in them, and can be undone`() = runBlocking {
        val id = install()
        val before = stored(id).actions
        val elsewhere = ScreenTexts.replace(store, mapOf("分享" to "忘記"))
        updater.update(id, meta(2), elsewhere)

        assertEquals(StoreUpdater.RestoreResult.Restored(id, 1), updater.restore(id))
        assertEquals(before, stored(id).actions)
        assertEquals("a restored flow can be updated again", false, updater.isModified(id))

        assertEquals(StoreUpdater.RestoreResult.Restored(id, 2), updater.restore(id))
        assertTrue("忘記" in textsOf(id))
        assertEquals(false, updater.isModified(id))
    }

    @Test
    fun `a secret answer is left out of an export and a log line`() = runBlocking {
        val id = install("door-code-4711", meta(1, secret = true))
        val mask = StoreSecrets(db.storeInstallDao()).maskFor(id)

        val exported = StoreJson.json.encodeToString(FlowJson.serializer(), FlowExportDocument.of(flows.getById(id)!!, emptyList(), mask))

        assertFalse("door-code-4711" in exported)
        assertFalse("4711" in mask.log("UI_TAP: \"door-code-4711\" not found"))
    }

    /** The same rule for a plain config field: what the user set in the editor is the answer now. */
    @Test
    fun `an ordinary answer changed since installing also survives an update`() = runBlocking {
        val ringer = decodeV1(
            """
            {"schema_version":1,"id":"11111111-1111-4111-8111-111111111111","name":"n","description":"",
             "tags":[],"enabled":false,"created_at":"2026-12-01T00:00:00Z","updated_at":"2026-12-01T00:00:00Z",
             "triggers":[{"id":"t1","type":"WIFI","config":{"event":"CONNECTED","ssid":""}}],
             "trigger_logic":"ANY","conditions":[],
             "actions":[{"id":"a1","type":"NOTIFICATION","config":{"title":"Home","message":"hi"},"order":0,"enabled":true}],
             "variables":[]}
            """,
        ).getOrThrow()
        fun meta(version: Int) = StoreMeta(
            "ringer", version, mapOf("en" to StoreMeta.Text("Ringer")),
            setup = listOf(SetupField("wifi", SetupField.Target("trigger", "t1", "ssid"), mapOf("en" to "Wi-Fi"))),
        )
        val id = (installer.install(meta(1), ringer, mapOf("wifi" to "Old")) as StoreInstaller.Result.Installed).flowId
        suspend fun set(ssid: String) = flows.updateExisting(id) { f ->
            f.copy(triggers = f.triggers.map { it.copy(configJson = JsonObject(it.configJson + ("ssid" to JsonPrimitive(ssid)))) })
        }

        set("New")
        assertTrue(updater.update(id, meta(2), ringer) is StoreUpdater.UpdateResult.Updated)
        assertEquals("New", flows.getById(id)!!.triggers.single().config["ssid"])

        // "Any Wi-Fi": the store would not take an empty answer, so it is not silently put back.
        set("")
        assertEquals(StoreUpdater.UpdateResult.Modified, updater.update(id, meta(3), ringer))
        assertEquals("", flows.getById(id)!!.triggers.single().config["ssid"])
    }
}
