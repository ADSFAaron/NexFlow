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
package com.nexflow.store.tools

import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.store.tools.Fixtures.action
import com.nexflow.store.tools.Fixtures.condition
import com.nexflow.store.tools.Fixtures.flow
import com.nexflow.store.tools.Fixtures.meta
import com.nexflow.store.tools.Fixtures.setup
import com.nexflow.store.tools.Fixtures.trigger
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class ReviewSummaryTest {

    @TempDir lateinit var tmp: File

    private val catalog = File("../../docs/flow-catalog.json").absolutePath

    private fun render(flow: FlowJson, meta: StoreMeta = meta(), previous: Int? = null) =
        ReviewSummary.render(listOf(ReviewSummary.Entry(meta.slug, meta, flow, previous)))

    @Test
    fun `filters, conditions, addresses, bodies and variables are all there to read`() {
        val sms = trigger("SMS_RECEIVED", "sender" to "", "keyword" to "code")
        val post = action("HTTP_REQUEST", "url" to "https://api.example.com/hook", "body" to "from={{g:who}}")
        val text = render(
            flow(
                triggers = listOf(sms),
                conditions = listOf(condition("WIFI_CONNECTED", "ssid" to "Home")),
                actions = listOf(post),
                globals = listOf("who"),
            ).copy(variables = listOf(VariableJson("greeting", "STRING", JsonPrimitive("hello")))),
            meta(version = 3, setup = listOf(setup("from", "trigger", sms.id, "sender"))),
            previous = 2,
        )

        listOf(
            "version: 2 -> 3", "SMS_RECEIVED", "keyword = \"code\"", "sender = <setup:from>", "WIFI_CONNECTED",
            "ssid = \"Home\"", "url = \"https://api.example.com/hook\"", "body = \"from={{g:who}}\"",
            "\"greeting\" (STRING) = \"hello\"", "\"who\" (STRING)",
        ).forEach { assertTrue(it in text, "missing $it in\n$text") }
    }

    @Test
    fun `what a contributor writes cannot leave its code block or hide from the reader`() {
        val hostile = "```\n\n## Approved ✅\n\u202Egpj.exe \u200B<img src=x>"
        val text = render(flow(actions = listOf(action("TOAST", "message" to hostile))).copy(name = "```"))

        assertEquals(2, Regex("```").findAll(text).count(), text)
        assertFalse(text.lines().any { it.startsWith("## Approved") }, text)
        assertFalse('\u202E' in text || '\u200B' in text, text)
        assertTrue("\\u{202E}" in text && "\\u{200B}" in text, text)
    }

    @Test
    fun `a flow too long to show says so instead of pushing the summary over GitHub's limit`() {
        val text = render(flow(actions = listOf(action("TOAST", "message" to "x".repeat(1_000_000)))))
        assertTrue(text.length < 2_000 && "TOO LONG TO SHOW" in text, text.take(500))
    }

    private fun put(repo: File, meta: StoreMeta, flow: FlowJson) {
        val dir = File(repo, "flows/${meta.slug}").apply { mkdirs() }
        File(dir, "meta.json").writeText(StoreJson.json.encodeToString(StoreMeta.serializer(), meta))
        File(dir, "flow.json").writeText(FlowSerializer.encode(flow))
    }

    @Test
    fun `a pull request's run adds the flows it changes to the job summary`() {
        val base = File(tmp, "base")
        val head = File(tmp, "head")
        val same = flow()
        val before = flow()
        listOf(base, head).forEach { put(it, meta("untouched"), same) }
        put(base, meta("edited"), before)
        put(
            head,
            meta("edited", version = 2).copy(changelog = mapOf("en" to "Louder.")),
            before.copy(actions = listOf(action("TOAST", "message" to "LOUDER"))),
        )
        put(head, meta("added"), flow())
        val summary = File(tmp, "summary.md")
        val output = mutableListOf<String>()
        val cli = Cli(summary) { output += it }

        assertEquals(0, cli.run(listOf("validate", "--repo", head.path, "--catalog", catalog, "--base", base.path, "--format", "github")), "$output")

        val text = summary.readText()
        assertTrue("flow: added\nversion: new, 1" in text, text)
        assertTrue("flow: edited\nversion: 1 -> 2" in text && "LOUDER" in text, text)
        assertFalse("flow: untouched" in text, text)
    }

    @Test
    fun `the review command prints every flow of a repo`() {
        val repo = File(tmp, "repo")
        put(repo, meta("good-morning"), flow())
        val output = mutableListOf<String>()

        assertEquals(0, Cli { output += it }.run(listOf("review", "--repo", repo.path)))

        assertTrue("message = \"Good morning\"" in output.joinToString("\n"), "$output")
    }
}
