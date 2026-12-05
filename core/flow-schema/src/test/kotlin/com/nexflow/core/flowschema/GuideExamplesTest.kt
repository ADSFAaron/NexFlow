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

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The example files the agent guide (docs/ui-automation/GENERATOR_CONTRACT.md) points at: a flow
 * as the phone records it, and the same flow after an agent's edit. Both are produced here, so
 * they are exactly what the app writes; both must import cleanly; and the edit must leave every
 * screen step as recorded — the guide's first rule, shown rather than only stated.
 *
 * A missing file is written and the test fails, so a format change shows up as a diff to review.
 */
class GuideExamplesTest {
    private val dir = File("../../docs/ui-automation/examples")
    private val pretty = Json { prettyPrint = true }
    private val settings = "com.android.settings"

    private val recorded: FlowJson by lazy {
        var n = 0
        RecordingFlowBuilder.build(
            listOf(
                RecordedStep.Start(settings),
                RecordedStep.Tap(settings, RecordedNode(className = "android.widget.LinearLayout", childText = "網路和網際網路")),
                RecordedStep.Tap(settings, RecordedNode(resourceId = "android:id/title", text = "網際網路")),
                RecordedStep.Tap(
                    settings,
                    RecordedNode(className = "android.widget.LinearLayout", childText = "HomeWiFi", status = "已連線"),
                ),
                RecordedStep.Tap(settings, RecordedNode(resourceId = "com.android.settings:id/button4", text = "分享")),
            ),
            "5f0c2a8e-3b1d-4c7a-9e2f-0a1b2c3d4e5f", "分享目前的 Wi‑Fi", "2026-12-05T09:00:00Z", "1.8.0",
        ) { "5f0c2a8e-3b1d-4c7a-9e2f-%012d".format(++n) }
    }

    /** "When I tap the NFC tag by the door, open the share screen and remind me to verify." */
    private val edited: FlowJson by lazy {
        val last = recorded.actions.maxOf { it.order }
        recorded.copy(
            triggers = recorded.triggers + TriggerJson(
                "8b6d4f2a-1c3e-4a5b-9d7f-6e5d4c3b2a10", "NFC_TAG", JsonObject(mapOf("tag_id" to JsonPrimitive(""))),
            ),
            actions = recorded.actions + ActionJson(
                "8b6d4f2a-1c3e-4a5b-9d7f-6e5d4c3b2a11", "TOAST",
                JsonObject(mapOf("message" to JsonPrimitive("驗證身分後，讓朋友掃描 QR code"))),
                order = last + 1, enabled = true,
            ),
        )
    }

    private fun golden(name: String, flow: FlowJson) {
        val text = pretty.encodeToString(FlowJson.serializer(), flow) + "\n"
        val file = File(dir, name)
        if (!file.exists()) {
            dir.mkdirs()
            file.writeText(text)
            throw AssertionError("Wrote ${file.path}; review and commit it")
        }
        assertEquals(text, file.readText(), "${file.path} no longer matches what the app writes")
    }

    private fun assertImports(flow: FlowJson) {
        val errors = FlowSchemaValidator.validate(flow, flavor = "github", appVersion = "1.8.0", expectedVersion = 2)
            .filter { it.isError }
        assertEquals(emptyList<ValidationError>(), errors)
        // Through the same decoder as an import, not only the in-memory model.
        assertTrue(FlowSerializer.decodeForVersion(FlowSerializer.encode(flow), 2).isSuccess)
    }

    /**
     * Every type, key and option the guide's tables name is one the app knows. An agent copies
     * these verbatim, so a renamed key would otherwise turn into flows that fail to import.
     * Quoted examples (`"HH:mm"`, `{}`) are literals, not names.
     */
    @Test
    fun `the guide's tables name only real types, keys and options`() {
        val guide = File("../../docs/ui-automation/GENERATOR_CONTRACT.md").readText()
        val catalog = FlowCatalog.bundled
        val sections = listOf(
            "## 觸發器" to catalog.triggers,
            "## 條件" to catalog.conditions,
            "## 一般動作" to catalog.actions,
        )
        val row = Regex("""^\|\s*((?:`[A-Z_]+`\s*)+)\|\s*(.*?)\|""", RegexOption.MULTILINE)
        val code = Regex("`([^`]+)`")
        val problems = mutableListOf<String>()
        var rows = 0
        for ((heading, steps) in sections) {
            val text = guide.substringAfter(heading).substringBefore("\n## ")
            for (match in row.findAll(text)) {
                rows++
                val names = code.findAll(match.groupValues[1]).map { it.groupValues[1] }
                val tokens = code.findAll(match.groupValues[2]).map { it.groupValues[1] }
                    .filterNot { it.startsWith("\"") || it.startsWith("{") }
                for (name in names) {
                    val step = steps[name] ?: run { problems += "$heading $name: no such type"; null } ?: continue
                    val known = step.keys.keys + step.keys.values.flatMap { it.values.orEmpty() }
                    tokens.filter { it !in known }.forEach { problems += "$heading $name: unknown `$it`" }
                }
            }
        }
        assertTrue(rows > 30, "Read only $rows table rows; did the headings change?")
        assertEquals(emptyList<String>(), problems)
    }

    @Test
    fun `the recorded example is what the recorder writes and imports`() {
        assertImports(recorded)
        golden("wifi-share.recorded.flow", recorded)
    }

    @Test
    fun `the edited example imports and keeps every screen step as recorded`() {
        assertImports(edited)
        val ui = { flow: FlowJson -> flow.actions.filter { it.type.startsWith("UI_") } }
        assertEquals(ui(recorded), ui(edited))
        assertEquals(edited.actions.indices.toList(), edited.actions.sortedBy { it.order }.map { it.order })
        golden("wifi-share.edited.flow", edited)
    }
}
