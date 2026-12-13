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
package com.nexflow.ui.flowimport

import android.content.ContentResolver
import android.net.Uri
import com.nexflow.BuildConfig
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.GlobalVariableJson
import com.nexflow.core.flowschema.ImportWarnings
import com.nexflow.core.flowschema.TriggerJson
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream

/**
 * A file that fails the schema is refused outright; one with only warnings still imports. And
 * importing never replaces a flow the user already has: a file whose id is already on this device
 * (your own export read back, a friend's flow shared twice) is saved as a new flow beside it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ImportViewModelTest {

    private val saved = mutableListOf<Flow>()
    private val flows = mockk<FlowRepository> {
        coEvery { getById(any()) } coAnswers { saved.firstOrNull { it.id == firstArg<String>() } }
        coEvery { insertIfAbsent(any()) } coAnswers {
            val incoming = firstArg<Flow>()
            val available = saved.none { it.id == incoming.id }
            if (available) saved += incoming
            available
        }
    }
    private val globals = mockk<GlobalVariableRepository>(relaxed = true) {
        coEvery { currentValues() } returns emptyMap()
    }
    private val vm by lazy { ImportViewModel(flows, globals) }

    @BeforeEach fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterEach fun reset() = Dispatchers.resetMain()

    private var n = 0
    private fun uuid() = "00000000-0000-4000-8000-%012d".format(n++)

    private fun file(
        id: String = uuid(),
        triggerLogic: String = "ANY",
        withTriggers: Boolean = true,
        triggerType: String = "TIME",
        actionType: String = "TOAST",
        actionConfig: JsonObject = JsonObject(emptyMap()),
    ) = FlowSerializer.encode(
        FlowJson(
            schemaVersion = 1, id = id, name = "Morning", description = "", tags = emptyList(),
            enabled = false, createdAt = "2026-01-01T00:00:00Z", updatedAt = "2026-01-01T00:00:00Z",
            triggers = if (withTriggers) listOf(TriggerJson(uuid(), triggerType, JsonObject(emptyMap()))) else emptyList(),
            triggerLogic = triggerLogic, conditions = emptyList(),
            actions = listOf(ActionJson(uuid(), actionType, actionConfig, order = 0, enabled = true)),
            variables = emptyList(),
            globalVariables = listOf(GlobalVariableJson("count", "INTEGER", "0")),
        ),
    )

    @Test
    fun `an importer that keeps no v2 flows rejects v2 before decoding its actions`() {
        val v1Only = ImportViewModel(flows, globals, acceptsV2 = false)
        v1Only.importFlowJson("""{"schema_version":2,"actions":false}""")

        assertEquals(R.string.flows_import_v2_unsupported, v1Only.result.value!!.readError)
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { globals.save(any(), any()) }
    }

    @Test
    fun `the schema_version in the file, not the build, picks v1 or v2`() {
        val v2 = FlowSerializer.decode(file()).getOrThrow().copy(
            schemaVersion = 2,
            requirements = FlowRequirements("1.8.0", listOf("github", "play"), emptyList()),
            execution = FlowExecution(),
        )
        for (acceptsV2 in listOf(true, false)) {
            val importer = ImportViewModel(flows, globals, acceptsV2 = acceptsV2)
            importer.importFlowJson(file())
            assertEquals(1, importer.result.value!!.imported, "a v1 file imports whether or not v2 does")
        }
        val noV2 = ImportViewModel(flows, globals, acceptsV2 = false)
        noV2.importFlowJson(FlowSerializer.encode(v2))
        assertEquals(R.string.flows_import_v2_unsupported, noV2.result.value!!.readError)
    }

    @Test
    fun `the build's own importer takes a v2 file wherever it can store one`() {
        val v2 = FlowSerializer.decode(file()).getOrThrow().copy(
            schemaVersion = 2,
            requirements = FlowRequirements("1.8.0", listOf(BuildConfig.FLAVOR), emptyList()),
            execution = FlowExecution(),
        )
        val importer = ImportViewModel(flows, globals)
        importer.importFlowJson(FlowSerializer.encode(v2))

        // Only the github flavor can run a v2 flow, so only it stores one; play says so instead.
        val result = importer.result.value!!
        if (BuildConfig.FLAVOR == "github") {
            assertEquals(1, result.imported, "${result.readErrorDetail} ${result.rejected}")
        } else {
            assertEquals(R.string.flows_import_v2_unsupported, result.readError)
            assertTrue(saved.isEmpty())
        }
    }

    @Test
    fun `a v2 file declaring image assets is refused, and an empty assets list is still read`() {
        val v2 = FlowSerializer.decode(file()).getOrThrow().copy(
            schemaVersion = 2,
            requirements = FlowRequirements("1.8.0", listOf(BuildConfig.FLAVOR), emptyList()),
            execution = FlowExecution(),
        )
        fun withAssets(assets: JsonArray): String = JsonObject(
            Json.parseToJsonElement(FlowSerializer.encode(v2)).jsonObject + ("assets" to assets),
        ).toString()

        val refused = ImportViewModel(flows, globals, acceptsV2 = true)
        refused.importFlowJson(withAssets(JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive("icon")))))))
        assertEquals(R.string.flows_import_parse_failed, refused.result.value!!.readError)
        assertTrue(refused.result.value!!.readErrorDetail.orEmpty().contains("image templates"))
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { globals.save(any(), any()) }

        // Flows exported before the templates were removed wrote `"assets": []`.
        val legacy = ImportViewModel(flows, globals, acceptsV2 = true)
        legacy.importFlowJson(withAssets(JsonArray(emptyList())))
        assertEquals(1, legacy.result.value!!.imported)
    }

    @Test
    fun `a file with a schema error is not saved, and creates no globals`() {
        vm.importFlowJson(file(triggerLogic = "SOME"))

        val result = vm.result.value!!
        assertTrue(result.failed)
        assertEquals(0, result.imported)
        assertTrue(result.rejected.single().startsWith("trigger_logic:"), "${result.rejected}")
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { globals.save(any(), any()) }
    }

    @Test
    fun `an unrecognized config key rejects the import before global declarations`() {
        vm.importFlowJson(file(actionConfig = JsonObject(mapOf("colour" to JsonPrimitive("red")))))
        assertTrue(vm.result.value!!.rejected.single().contains("unknown key \"colour\" for TOAST"))
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { globals.save(any(), any()) }
    }

    @Test
    fun `a file with only warnings still imports, with the warning shown`() {
        // A flow with no triggers yet is something the editor itself allows.
        vm.importFlowJson(file(withTriggers = false))

        val result = vm.result.value!!
        assertEquals(false, result.failed)
        assertEquals(1, result.imported)
        assertEquals(1, saved.size)
        assertTrue(result.warnings.any { it.code == ImportWarnings.SCHEMA_ERROR && "triggers" in it.args })
    }

    @Test
    fun `a rejected step is named by its number and type, not only by a field path`() {
        vm.importFlowJson(file(actionConfig = JsonObject(mapOf("colour" to JsonPrimitive("red")))))
        assertEquals(listOf(RejectedStep(1, "TOAST")), vm.result.value!!.rejectedSteps)
    }

    @Test
    fun `types from a newer NexFlow are reported, not silently swapped`() {
        vm.importFlowJson(file(triggerType = "FUTURE_TRIGGER", actionType = "FUTURE_ACTION"))

        val result = vm.result.value!!
        assertEquals(0, result.imported)
        assertTrue(result.rejected.any { "FUTURE_TRIGGER" in it })
        assertTrue(result.rejected.any { "FUTURE_ACTION" in it })
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { globals.save(any(), any()) }
    }

    @Test
    fun `flavor restricted types are rejected before saving`() {
        vm.importFlowJson(file(triggerType = "SMS_RECEIVED", actionType = "SEND_SMS"))
        val result = vm.result.value!!
        if (BuildConfig.FLAVOR == "play") {
            assertTrue(result.rejected.any { "SMS_RECEIVED" in it })
            assertTrue(result.rejected.any { "SEND_SMS" in it })
            assertTrue(saved.isEmpty())
            coVerify(exactly = 0) { globals.save(any(), any()) }
        } else {
            assertEquals(1, result.imported)
        }
    }

    @Test
    fun `a flow new to this device keeps the id from the file`() {
        vm.importFlowJson(file(id = SHARED))

        assertEquals(listOf(SHARED), saved.map { it.id })
    }

    @Test
    fun `a flow whose id is already taken is saved as a new flow beside it`() {
        vm.importFlowJson(file(id = SHARED))
        // No triggers: a warning, so there is something to check the flow id of.
        vm.importFlowJson(file(id = SHARED, withTriggers = false))

        assertEquals(2, saved.size)
        assertEquals(SHARED, saved[0].id)
        assertNotEquals(SHARED, saved[1].id, "the existing flow must not be overwritten")
        // Warnings point at the flow that was actually saved, so the review UI opens the copy.
        val warnings = vm.result.value!!.warnings
        assertTrue(warnings.isNotEmpty())
        warnings.forEach { assertEquals(saved[1].id, it.flowId) }
    }

    @Test
    fun `returning to review drops only the step calibrated in storage`() = runBlocking {
        val base = FlowSerializer.decode(file(withTriggers = false,
            actionConfig = JsonObject(mapOf("message" to JsonPrimitive("Fixture"))))).getOrThrow()
        val first = base.actions.single().copy(origin = ActionOrigin(
            description = "Select an on-device target", bindingStatus = BindingStatus.NEEDS_BINDING,
        ))
        val second = first.copy(id = uuid(), order = 1)
        val v2 = base.copy(
            schemaVersion = 2,
            actions = listOf(first, second),
            requirements = FlowRequirements("1.8.0", listOf(BuildConfig.FLAVOR), emptyList()),
            execution = FlowExecution(),
        )
        val importer = ImportViewModel(flows, globals, acceptsV2 = true)
        importer.importFlowJson(FlowSerializer.encode(v2))
        val initial = checkNotNull(importer.result.value)
        val pending = initial.warnings.filter { it.code == ImportWarnings.NEEDS_BINDING }
        assertEquals(listOf(first.id, second.id), pending.map { it.itemId })
        assertEquals(listOf("TOAST", "Select an on-device target"), pending.first().args)

        importer.refreshReview()
        assertEquals(initial, importer.result.value)

        val stored = saved.single()
        saved[0] = stored.copy(actions = stored.actions.map { action ->
            if (action.id == first.id) action.copy(origin = action.origin?.copy(bindingStatus = BindingStatus.VERIFIED))
            else action
        })
        importer.refreshReview()
        val remaining = checkNotNull(importer.result.value)
        assertEquals(1, remaining.imported)
        assertEquals(initial.warnings.filterNot { it.code == ImportWarnings.NEEDS_BINDING && it.itemId == first.id },
            remaining.warnings)

        importer.clearResult()
        importer.refreshReview()
        assertEquals(null, importer.result.value)
    }

    @Test
    fun `oversized documents surface a read error without storing anything`() = runBlocking {
        val uri = mockk<Uri> { every { scheme } returns ContentResolver.SCHEME_CONTENT }
        val resolver = mockk<ContentResolver> {
            every { openInputStream(uri) } returns ByteArrayInputStream(ByteArray(2 * 1024 * 1024 + 1))
        }
        vm.importDocument(resolver, uri)

        val result = withTimeout(5_000) { vm.result.filterNotNull().first() }
        assertEquals(R.string.flows_import_file_too_large, result.readError)
        assertTrue(result.failed)
        assertTrue(saved.isEmpty())
        coVerify(exactly = 0) { globals.save(any(), any()) }
    }

    private companion object {
        const val SHARED = "11111111-1111-4111-8111-111111111111"
    }
}
