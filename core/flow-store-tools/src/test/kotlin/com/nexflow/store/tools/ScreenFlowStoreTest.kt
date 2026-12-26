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

import com.nexflow.core.flowschema.ActionJson
import com.nexflow.core.flowschema.ActionOrigin
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.CoordinateSpace
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.OcrLanguage
import com.nexflow.core.flowschema.QueryProperty
import com.nexflow.core.flowschema.QuerySource
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.SourceGeometry
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreExport.ScreenChoice
import com.nexflow.core.flowschema.StoreExport.ScreenText
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiQueryConfig
import com.nexflow.core.flowschema.UiSetTextConfig
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.core.flowschema.WindowKind
import com.nexflow.core.flowschema.requirementsFor
import com.nexflow.store.tools.Fixtures.action
import com.nexflow.store.tools.Fixtures.meta
import com.nexflow.store.tools.Fixtures.trigger
import com.nexflow.store.tools.Fixtures.uuid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.serializer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

/** Flows that find things on screen, from the author's phone to the store's check (P7). */
class ScreenFlowStoreTest {

    private val app = "com.example.app"
    private val validator = StoreValidator(Fixtures.catalog)
    private val builder = SubmissionBuilder(Fixtures.catalog)
    private val zh = StoreMeta.TestedOn("zh-TW")

    private fun exact(value: String) = TextMatch(TextMatchMode.EXACT, value)
    private fun label(value: String, pkg: String = app) = TargetSpec(Locator.Node(pkg, text = exact(value)))
    private inline fun <reified T> json(value: T): JsonObject = Json.encodeToJsonElement(serializer<T>(), value).jsonObject

    private fun step(type: String, config: JsonObject = JsonObject(emptyMap()), policy: ActionPolicy? = null) =
        ActionJson(uuid(), type, config, 0, true, policy)

    private fun tap(target: TargetSpec) = step("UI_TAP", json(UiTapConfig(target)))
    private fun type(text: String) = step("UI_SET_TEXT", json(UiSetTextConfig(text, label("Search"))))

    private fun flow(
        vararg actions: ActionJson,
        apps: List<String> = listOf(app),
        trigger: String = "MANUAL",
        variables: List<VariableJson> = emptyList(),
    ): FlowJson = Fixtures.flow(triggers = listOf(trigger(trigger)), actions = actions.mapIndexed { i, a -> a.copy(order = i) })
        .copy(execution = FlowExecution(allowedPackages = apps), variables = variables)
        .let { it.copy(requirements = Fixtures.catalog.requirementsFor(it)) }

    private fun check(flow: FlowJson, meta: StoreMeta = meta().copy(testedOn = zh)) = validator.check(meta.slug, meta, flow)

    private fun assertOk(flow: FlowJson, meta: StoreMeta = meta().copy(testedOn = zh)) =
        assertEquals(emptyList<String>(), check(flow, meta).problems)

    private fun assertFails(flow: FlowJson, containing: String, meta: StoreMeta = meta().copy(testedOn = zh)) {
        val problems = check(flow, meta).problems
        assertTrue(problems.any { containing in it }, "expected \"$containing\", got $problems")
    }

    private fun wifiShare() =
        FlowSerializer.decode(File("../../docs/ui-automation/examples/wifi-share.recorded.flow").readText()).getOrThrow()

    private fun draft(choices: Map<String, ScreenChoice>) = SubmissionBuilder.Draft(
        slug = "share-current-wifi", language = "zh-TW", title = "分享目前的 Wi‑Fi", description = "", tags = listOf("wifi"),
        screenChoices = choices, testedOn = zh,
    )

    private val labels = listOf("網路和網際網路", "網際網路", "已連線", "分享").associateWith { ScreenChoice(ScreenText.PUBLIC) }

    @Test
    fun `sharing the current wi-fi goes to the store without the author's network, and asks for nothing`() {
        val built = builder.build(wifiShare(), draft(labels + ("HomeWiFi" to ScreenChoice(ScreenText.REMOVE))))

        assertEquals(emptyList<String>(), built.problems)
        assertFalse("HomeWiFi" in SubmissionBuilder.packageText(built.submission))
        assertEquals(emptyList<SetupField>(), built.submission.meta.setup)
        assertEquals(listOf("com.android.settings"), built.submission.flow.execution!!.allowedPackages)
        assertEquals(listOf("UI_TAP"), built.risks)
        assertEquals(listOf("github"), validator.check("share-current-wifi", built.submission.meta, built.submission.flow).flavors)
    }

    @Test
    fun `asked of the installer, one answer fills every place the name was`() {
        val built = builder.build(wifiShare(), draft(labels + ("HomeWiFi" to ScreenChoice(ScreenText.ASK, label = "你的 Wi‑Fi"))))

        assertEquals(emptyList<String>(), built.problems)
        val field = built.submission.meta.setup.single()
        assertEquals(SetupField.Target.screenText(field.id), field.target)
        assertEquals("你的 Wi‑Fi", field.label["zh-TW"])
        assertFalse("HomeWiFi" in SubmissionBuilder.packageText(built.submission))
        val filled = ScreenTexts.fill(built.submission.flow, mapOf(field.id to "Cafe"))
        assertEquals(2, ScreenTexts.uses(filled).count { it.value == "Cafe" }, "the wait and the tap")
    }

    @Test
    fun `a text nobody decided about stops the submission`() {
        val built = builder.build(wifiShare(), draft(labels))
        assertTrue(built.problems.any { "HomeWiFi" in it && "decide" in it }, "${built.problems}")
        // Even so, what is most likely the author's own is not in it.
        assertFalse("HomeWiFi" in SubmissionBuilder.packageText(built.submission))
    }

    @Test
    fun `a text that cannot be left out is reported, and still not published`() {
        val built = builder.build(
            wifiShare(),
            draft(labels + mapOf("HomeWiFi" to ScreenChoice(ScreenText.REMOVE), "已連線" to ScreenChoice(ScreenText.REMOVE))),
        )
        assertTrue(built.problems.any { "cannot be left out" in it }, "${built.problems}")
        assertFalse("HomeWiFi" in SubmissionBuilder.packageText(built.submission))
    }

    @Test
    fun `a step still waiting for its target stops the submission`() {
        val pending = flow(tap(label("Send")).copy(origin = ActionOrigin(bindingStatus = BindingStatus.NEEDS_BINDING)))
        val built = builder.build(pending, draft(mapOf("Send" to ScreenChoice(ScreenText.PUBLIC))))
        assertTrue(built.problems.any { "choose what it acts on" in it }, "${built.problems}")
    }

    @Test
    fun `the address a recording starts at is for the author to look at, and may stay`() {
        val open = action("OPEN_URL", "url" to "https://example.com/u/aaron")
        val export = flow(open, tap(label("Next")))
        val url = StoreExport.candidates(export).single()
        assertTrue(url.mayStay)

        val next = mapOf("Next" to ScreenChoice(ScreenText.PUBLIC))
        val kept = builder.build(export, draft(next).copy(choices = mapOf(url.target to StoreExport.Choice(moveToSetup = false))))
        assertEquals(emptyList<String>(), kept.problems)
        val asked = builder.build(export, draft(next).copy(choices = mapOf(url.target to StoreExport.Choice())))
        assertEquals(emptyList<String>(), asked.problems)
        assertFalse("aaron" in SubmissionBuilder.packageText(asked.submission))
        // Not a question for a flow that only opens a link, which was always published as written.
        assertEquals(emptyList<StoreExport.Candidate>(), StoreExport.candidates(Fixtures.flow(actions = listOf(open))))
    }

    @Test
    fun `apps the flow no longer acts in, and last answers, stay with the author`() {
        val export = flow(
            action("OPEN_APP", "package_name" to app), type("{{who}}"),
            apps = listOf(app, "com.example.left"),
            variables = listOf(VariableJson("who", "STRING", JsonPrimitive("Aaron"), askOnRun = true)),
        )
        val built = builder.build(export, draft(mapOf("Search" to ScreenChoice(ScreenText.PUBLIC))))
        assertEquals(emptyList<String>(), built.problems)
        val text = SubmissionBuilder.packageText(built.submission)
        assertFalse("com.example.left" in text || "Aaron" in text, text)
        assertEquals(emptyList<SetupField>(), built.submission.meta.setup, "the app it acts in is not a question")
    }

    // One flow bent at a time, for a hostile author.

    @Test
    fun `any trigger is taken, and the review says so`() {
        val nightly = flow(tap(label("Send")), trigger = "SCREEN_ON").let {
            it.copy(triggers = listOf(trigger("TIME", "time" to "03:00", "repeat" to "DAILY")))
        }
        assertOk(nightly)
        val review = ReviewSummary.render(listOf(ReviewSummary.Entry("x", meta().copy(testedOn = zh), nightly)))
        assertTrue("CONTROLS THE SCREEN of: com.example.app" in review && "STARTS BY ITSELF: TIME" in review, review)
        assertTrue("\"Send\"" in review.substringAfter("text on screen"), review)
    }

    @Test
    fun `settings are allowed, the pages that grant and install are not`() {
        assertOk(flow(tap(label("Wi‑Fi", "com.android.settings")), apps = listOf("com.android.settings")))
        listOf("com.google.android.permissioncontroller", "com.android.vending", "com.adsf.nexflow").forEach {
            assertFails(flow(tap(label("Allow", it)), apps = listOf(it)), "may not act in $it")
        }
    }

    @Test
    fun `the apps declared are the apps used`() {
        assertFails(flow(tap(label("Send")), apps = listOf(app, "com.example.bank")), "no step acts in com.example.bank")
        assertFails(flow(tap(label("Send")), apps = emptyList()), "must be listed in execution.allowed_packages")
        assertFails(
            flow(action("OPEN_APP", "package_name" to "com.example.other"), tap(label("Send"))),
            "package_name: personal data must be empty or a setup field",
        )
    }

    @Test
    fun `the screen is not read into the flow`() {
        val query = step("UI_QUERY", json(UiQueryConfig(QueryProperty.TEXT, QuerySource.NODE, "seen", target = label("Balance"))))
        assertFails(flow(query, variables = listOf(VariableJson("seen", "STRING", JsonPrimitive("")))), "does not take UI_QUERY steps")
    }

    @Test
    fun `only text and ids find things`() {
        val point = Locator.Point(app, CoordinateSpace.CONTENT_NORMALIZED, 0.5, 0.5, SourceGeometry(100, 100, 0), Locator.Node(app, text = exact("Pay")))
        val ocr = Locator.Ocr(app, exact("Pay"), OcrLanguage.LATIN)
        listOf(point, ocr).forEach { assertFails(flow(tap(TargetSpec(it))), "only by their text or id") }
        assertFails(flow(tap(TargetSpec(Locator.Node(app, text = exact("Pay")), listOf(ocr)))), "only by their text or id")
        val stable = step("UI_WAIT", policy = ActionPolicy(preconditions = listOf(UiPredicate.RegionStable(app, Region(0.0, 0.0, 1.0, 1.0)))))
        assertFails(flow(stable), "only by their text or id")
        assertFails(flow(tap(TargetSpec(Locator.Node(app, window = WindowKind.SYSTEM, text = exact("Allow"))))), "own windows")
    }

    @Test
    fun `what a step looks for is written out`() {
        assertFails(flow(tap(label("{{trigger.text}}"))), "must be written out")
        assertFails(flow(tap(label("Pay {{setup.who}}"))), "must be written out")
        val hidden = step("UI_WAIT", policy = ActionPolicy(preconditions = listOf(UiPredicate.TargetPresent(label("{{g:x}}")))))
        assertFails(flow(hidden), "must be written out")
    }

    @Test
    fun `a stranger does not decide what is typed`() {
        assertOk(flow(type("hello")))
        assertFails(flow(type("{{trigger.text}}")), "may not use data from outside the phone")
        val copied = action("SET_VARIABLE", "variable_name" to "copy", "value" to "{{trigger.body}}")
        assertFails(
            flow(copied, type("{{copy}}"), variables = listOf(VariableJson("copy", "STRING", JsonPrimitive("")))),
            "may not use data from outside the phone",
        )
    }

    @Test
    fun `placeholders and setup fields match one to one`() {
        val asking = flow(tap(label("{{setup.who}}")))
        val field = SetupField("who", SetupField.Target.screenText("who"), mapOf("en" to "Name"))
        fun with(vararg fields: SetupField) = meta(setup = fields.toList()).copy(testedOn = zh)

        assertOk(asking, with(field))
        assertFails(asking, "no screen_text setup field has the id who")
        assertFails(flow(tap(label("Send"))), "no screen step uses {{setup.who}}", with(field))
        assertFails(asking, "a screen text is always needed", with(field.copy(optional = true)))
        assertFails(asking, "key must be who", with(field.copy(target = SetupField.Target.screenText("other"))))
        assertFails(asking, "action_path", with(field, SetupField("p", SetupField.Target("action_path", asking.actions[0].id, "/config"), mapOf("en" to "x"))))
    }

    @Test
    fun `the phone it was tried on is named`() {
        val f = flow(tap(label("Send")))
        assertFails(f, "tested_on: name the phone language", meta())
        assertFails(f, "not a language tag", meta().copy(testedOn = StoreMeta.TestedOn("Chinese (Taiwan)")))
        assertFails(f, "tested_on.android", meta().copy(testedOn = StoreMeta.TestedOn("en", android = "<b>16</b>")))
        assertOk(f, meta().copy(testedOn = StoreMeta.TestedOn("en-US", "16", "Sony")))
    }
}
