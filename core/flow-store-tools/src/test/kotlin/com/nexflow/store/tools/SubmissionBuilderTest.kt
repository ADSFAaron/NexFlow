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

import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.store.tools.Fixtures.action
import com.nexflow.store.tools.Fixtures.flow
import com.nexflow.store.tools.Fixtures.trigger
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the app's export wizard hands over: a package the store accepts, with nothing of the
 * author's in it. The privacy half is the point; a leak here is published in a public issue.
 */
class SubmissionBuilderTest {

    private val builder = SubmissionBuilder(Fixtures.catalog)

    private val wifi = trigger("WIFI", "event" to "CONNECTED", "ssid" to "Aaron-Home-5G")
    private val http = action(
        "HTTP_REQUEST", "url" to "https://api.example.com/arrived", "method" to "POST",
        "headers" to "Authorization: Bearer sk-live-123456",
    )
    private val sms = action("SEND_SMS", "number" to "+886912345678", "message" to "I am home")
    private val export = flow(triggers = listOf(wifi), actions = listOf(http, sms)).copy(
        enabled = true,
        author = "Aaron Private Name",
    )

    private fun draft(choices: Map<SetupField.Target, StoreExport.Choice> = emptyMap()) = SubmissionBuilder.Draft(
        slug = "home-arrival", language = "en", title = "Home arrival", description = "Tells someone I am home.",
        tags = listOf("home"), choices = choices,
    )

    @Test
    fun `candidates lists every personal value and nothing else`() {
        val found = StoreExport.candidates(export)

        assertEquals(listOf("ssid", "headers", "number"), found.map { it.key })
        assertEquals(listOf(false, true, false), found.map { it.secretByDefault })
        assertEquals("Aaron-Home-5G", found.first().value)
    }

    @Test
    fun `a flow with the defaults passes the same checks as the store CI`() {
        val built = builder.build(export, draft())

        assertEquals(emptyList<String>(), built.problems)
        assertEquals(listOf("SEND_SMS", "HTTP_REQUEST").sorted(), built.risks)
    }

    @Test
    fun `the package carries none of the author's own values`() {
        val built = builder.build(export, draft())
        val text = SubmissionBuilder.packageText(built.submission)

        for (private in listOf("Aaron-Home-5G", "sk-live-123456", "Bearer", "+886912345678", "Aaron Private Name")) {
            assertFalse(private in text, "\"$private\" must not be in the submission")
        }
        assertFalse(built.submission.flow.enabled, "a store flow ships switched off")
        assertEquals(listOf("ssid", "headers", "number"), built.submission.meta.setup.map { it.id })
    }

    @Test
    fun `the package is what the store form reads, and it validates once unpacked`() {
        val built = builder.build(export, draft())
        val root = StoreJson.json.parseToJsonElement(SubmissionBuilder.packageText(built.submission)).jsonObject

        assertEquals(setOf("flow", "meta"), root.keys)
        val meta = StoreJson.json.decodeFromJsonElement(StoreMeta.serializer(), root.getValue("meta"))
        val flow = FlowSerializer.decode(root.getValue("flow").toString()).getOrThrow()
        val report = StoreValidator(Fixtures.catalog).check("home-arrival", meta, flow)
        assertEquals(emptyList<String>(), report.problems)
    }

    @Test
    fun `secret is the author's choice, not only the default`() {
        val headers = StoreExport.candidates(export).first { it.key == "headers" }.target
        val ssid = StoreExport.candidates(export).first { it.key == "ssid" }.target

        val built = builder.build(
            export,
            draft(mapOf(headers to StoreExport.Choice(secret = false), ssid to StoreExport.Choice(secret = true))),
        )

        assertEquals(mapOf("ssid" to true, "headers" to false, "number" to false), built.submission.meta.setup.associate { it.id to it.secret })
    }

    @Test
    fun `the author words what the installer is asked, and a blank label falls back to the key`() {
        val targets = StoreExport.candidates(export).associate { it.key to it.target }

        val built = builder.build(
            export,
            draft(
                mapOf(
                    targets.getValue("ssid") to StoreExport.Choice(label = "  Your home Wi-Fi name "),
                    targets.getValue("number") to StoreExport.Choice(label = "   "),
                ),
            ),
        )

        assertEquals(emptyList<String>(), built.problems)
        val labels = built.submission.meta.setup.associate { it.id to it.label.getValue("en") }
        assertEquals("Your home Wi-Fi name", labels["ssid"])
        assertEquals("Number", labels["number"])
        assertEquals("Headers", labels["headers"])
    }

    @Test
    fun `keeping a personal value in the flow is refused, so it can never be submitted by accident`() {
        val ssid = StoreExport.candidates(export).first { it.key == "ssid" }.target

        val built = builder.build(export, draft(mapOf(ssid to StoreExport.Choice(moveToSetup = false))))

        assertFalse(built.ok)
        assertTrue(built.problems.any { "ssid" in it && "setup" in it }, "${built.problems}")
    }

    @Test
    fun `a bad slug or a blank title is reported`() {
        val built = builder.build(export, draft().copy(slug = "Home Arrival", title = ""))

        assertTrue(built.problems.any { "slug" in it }, "${built.problems}")
        assertTrue(built.problems.any { "title" in it }, "${built.problems}")
    }

    @Test
    fun `numeric step ids from an imported flow are replaced, and the setup still points at them`() {
        val imported = export.copy(
            triggers = listOf(wifi.copy(id = "1001")),
            actions = listOf(http.copy(id = "2001"), sms.copy(id = "2002")),
        )

        val built = builder.build(imported, draft())

        assertEquals(emptyList<String>(), built.problems)
        val flow = built.submission.flow
        assertTrue((flow.triggers.map { it.id } + flow.actions.map { it.id }).none { it.length < 36 })
        assertEquals(flow.triggers.single().id, built.submission.meta.setup.first { it.id == "ssid" }.target.item)
        assertEquals(flow.triggers.single().id, builder.build(imported, draft()).submission.flow.triggers.single().id, "same input, same ids")
    }

    @Test
    fun `choices made on the prepared flow still apply when the original ids were numeric`() {
        val imported = export.copy(triggers = listOf(wifi.copy(id = "1001")))
        val prepared = builder.prepare(imported)
        val ssid = StoreExport.candidates(prepared).first { it.key == "ssid" }.target

        val built = builder.build(prepared, draft(mapOf(ssid to StoreExport.Choice(moveToSetup = false))))

        assertFalse(built.ok, "the choice to keep the Wi-Fi name must be seen, not lost to renumbering")
    }

    @Test
    fun `two values for the same key get distinct setup ids`() {
        val two = flow(triggers = listOf(trigger("WIFI", "event" to "CONNECTED", "ssid" to "A"), trigger("WIFI", "event" to "DISCONNECTED", "ssid" to "B")))

        val built = builder.build(two, draft())

        assertEquals(listOf("ssid", "ssid_2"), built.submission.meta.setup.map { it.id })
        assertEquals(emptyList<String>(), built.problems)
    }
}
