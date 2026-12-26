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

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PolymorphicKind
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.elementDescriptors
import kotlinx.serialization.descriptors.elementNames
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File

class ScreenTextsTest {

    private val app = "com.example.app"

    private fun exact(value: String) = TextMatch(TextMatchMode.EXACT, value)
    private fun label(value: String) = TargetSpec(Locator.Node(app, text = exact(value)))

    private inline fun <reified T> json(value: T): JsonObject = Json.encodeToJsonElement(kotlinx.serialization.serializer<T>(), value).jsonObject

    private var n = 0
    private fun step(type: String, config: JsonObject, policy: ActionPolicy? = null) =
        ActionJson("a${n++}", type, config, n, true, policy)

    private fun tap(target: TargetSpec) = step("UI_TAP", json(UiTapConfig(target)))
    private fun wait(vararg predicates: UiPredicate) = step("UI_WAIT", JsonObject(emptyMap()), ActionPolicy(preconditions = predicates.toList()))

    private fun flow(vararg actions: ActionJson) = wifiShare().copy(actions = actions.toList())

    private fun wifiShare(): FlowJson =
        FlowSerializer.decode(File("../../docs/ui-automation/examples/wifi-share.recorded.flow").readText()).getOrThrow()

    @Test
    fun `sharing the current wi-fi works without the network's name`() {
        val texts = ScreenTexts.texts(wifiShare())
        assertEquals(listOf("網路和網際網路", "網際網路", "HomeWiFi", "已連線", "分享"), texts.map { it.value })

        val network = texts.first { it.value == "HomeWiFi" }
        assertTrue(network.removable)
        assertEquals("已連線", network.insteadOf, "the row's state is what it is found by instead")
        assertEquals(listOf("HomeWiFi"), texts.filter { it.likelyPersonal }.map { it.value }, "labels of the app are not flagged")

        val without = ScreenTexts.without(wifiShare(), setOf("HomeWiFi"))!!
        assertFalse("HomeWiFi" in FlowSerializer.encode(without))
        // Both the wait and the tap after it look for the row in that state.
        val status = TargetSpec(Locator.Node("com.android.settings", text = TextMatch(TextMatchMode.STARTS_WITH, "已連線")))
        assertEquals(UiPredicate.TargetPresent(status), without.actions[5].policy!!.preconditions.last())
        assertEquals(status, (V2Actions.decode("UI_TAP", without.actions[6].config, "") as UiTapConfig).target)
        // The other steps are left exactly as they were written.
        assertEquals(wifiShare().actions.filterIndexed { i, _ -> i !in 5..6 }, without.actions.filterIndexed { i, _ -> i !in 5..6 })
    }

    @Test
    fun `a text nothing else stands in for cannot be left out`() {
        assertFalse(ScreenTexts.texts(wifiShare()).first { it.value == "分享" }.removable)
        assertNull(ScreenTexts.without(wifiShare(), setOf("分享")))
        // Each could go alone, but not both: the row would have nothing left.
        assertNull(ScreenTexts.without(wifiShare(), setOf("HomeWiFi", "已連線")))
    }

    @Test
    fun `a page check goes with its text, the step's own wait does not`() {
        val own = UiPredicate.TargetPresent(TargetSpec(Locator.Node(app, resourceId = "$app:id/next")))
        val checked = flow(wait(UiPredicate.AppForeground(app), UiPredicate.TargetAbsent(label("Aaron")), own))
        assertEquals(listOf(UiPredicate.AppForeground(app), own), ScreenTexts.without(checked, setOf("Aaron"))!!.actions.single().policy!!.preconditions)

        val onlyThis = flow(wait(UiPredicate.AppForeground(app), UiPredicate.TargetPresent(label("Aaron"))))
        assertNull(ScreenTexts.without(onlyThis, setOf("Aaron")))
        val assertion = flow(step("UI_ASSERT", JsonObject(emptyMap()), ActionPolicy(preconditions = listOf(UiPredicate.TargetPresent(label("Aaron")), own))))
        assertNull(ScreenTexts.without(assertion, setOf("Aaron")), "what a step asserts is never dropped")
    }

    @Test
    fun `an occurrence counts the matches of one locator, so that one stays`() {
        val target = TargetSpec(Locator.Node(app, text = exact("Aaron")), listOf(Locator.Node(app, resourceId = "$app:id/row")), occurrence = 1)
        assertNull(ScreenTexts.without(flow(tap(target)), setOf("Aaron")))
    }

    @Test
    fun `every place a text can be written is found, filled and blanked`() {
        val row = Locator.Node(
            app, text = exact("t1"), contentDescription = exact("t2"),
            ancestor = Locator.Node(app, text = exact("t3")),
            descendant = Locator.Node(app, contentDescription = exact("t4")),
        )
        val everywhere = flow(
            step("UI_TAP", json(UiTapConfig(TargetSpec(row, listOf(Locator.Ocr(app, exact("t5"), OcrLanguage.LATIN, anchor = Locator.Node(app, text = exact("t6")))))))),
            step("UI_SCROLL_TO", json(UiScrollToConfig(ScrollDirection.DOWN, label("t7"), container = label("t8")))),
            step(
                "UI_SET_TEXT", json(UiSetTextConfig("t9", label("t10"))),
                ActionPolicy(
                    preconditions = listOf(UiPredicate.TargetEnabled(label("t11"))),
                    postconditions = listOf(UiPredicate.TextEquals(label("t12"), "t13")),
                    resumePreconditions = listOf(UiPredicate.CheckedEquals(label("t14"), true)),
                ),
            ),
        )
        val all = (1..14).map { "t$it" }.toSet()
        val uses = ScreenTexts.uses(everywhere)
        assertEquals(all, uses.map { it.value }.toSet())
        assertEquals(setOf("t9"), uses.filter { it.role == ScreenTexts.Role.TYPED }.map { it.value }.toSet())
        assertEquals(setOf("t13"), uses.filter { it.role == ScreenTexts.Role.EXPECTED }.map { it.value }.toSet())

        val asked = ScreenTexts.replace(everywhere, all.associateWith(ScreenTexts::placeholder))
        assertTrue(ScreenTexts.uses(asked).all { ScreenTexts.placeholderId(it.value) != null })
        assertEquals(everywhere, ScreenTexts.fill(asked, all.associateWith { it }), "filling in the same words gives the same flow")

        val blank = ScreenTexts.blank(everywhere, uses.map { it.action to it.pointer }.toSet())
        assertTrue(ScreenTexts.uses(blank).all { it.value.isEmpty() })
        assertEquals(everywhere, ScreenTexts.blank(everywhere, setOf("gone" to "/config/target")), "a place that is gone is skipped")
    }

    /**
     * A field added to the format that holds words from the screen must be read by [ScreenTexts], or
     * the store would publish it unseen. This lists every string the steps can hold; a new one fails
     * here until someone says which kind it is.
     */
    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `every string a screen step can hold is known to be words from the screen or not`() {
        val found = sortedSetOf<String>()
        val seen = mutableSetOf<SerialDescriptor>()
        fun walk(descriptor: SerialDescriptor, name: String) {
            if (descriptor.kind == PrimitiveKind.STRING) {
                found += name
                return
            }
            if (descriptor.kind is PolymorphicKind) {
                descriptor.elementDescriptors.last().elementDescriptors.forEach { walk(it, name) }
                return
            }
            val children = descriptor.elementNames.zip(descriptor.elementDescriptors)
            if (descriptor.serialName.substringAfterLast('.').removeSuffix("?") == "TextMatch") {
                found += "$name (match)"
                return
            }
            if (!seen.add(descriptor)) return
            val list = descriptor.serialName.startsWith("kotlin.collections")
            val owner = descriptor.serialName.substringAfterLast('.').removeSuffix("?")
            children.forEach { (key, child) -> walk(child, if (list) name else "$owner.$key") }
        }
        V2Actions.configDescriptors().filterKeys { it != "TEXT_TRANSFORM" }.forEach { (_, d) -> walk(d, "") }
        walk(ActionPolicy.serializer().descriptor, "")

        val words = setOf(
            "NODE.text (match)", "NODE.content_description (match)", "OCR.text (match)",
            "TEXT_EQUALS.value", "UiSetTextConfig.text",
        )
        val notWords = setOf(
            // Names inside an app's code, the same for everyone who has it.
            "NODE.package_name", "OCR.package_name", "POINT.package_name", "APP_FOREGROUND.package_name",
            "REGION_STABLE.package_name", "GestureSpec.package_name", "NODE.resource_id", "NODE.class_name",
            // Coordinates, which are personal settings with rules of their own.
            "UiTapConfig.x", "UiTapConfig.y", "UiTapConfig.duration", "UiGestureConfig.x1", "UiGestureConfig.y1",
            "UiGestureConfig.x2", "UiGestureConfig.y2", "UiGestureConfig.duration",
            // Written by the author for the reader, like a notification's text.
            "UiWaitForUserConfig.message",
            // Names of variables, in a step the store does not take.
            "UiQueryConfig.output_variable", "UiQueryConfig.status_variable",
        )
        assertEquals((words + notWords).toSortedSet(), found)
    }

    @Test
    fun `variables alone are not a text to decide about, and coordinates have none`() {
        val typed = flow(step("UI_SET_TEXT", json(UiSetTextConfig("{{input_1}}", TargetSpec(Locator.Node(app, resourceId = "$app:id/name"))))))
        assertEquals(emptyList<ScreenTexts.Text>(), ScreenTexts.texts(typed))
        val point = flow(step("UI_TAP", json(UiTapConfig(x = "1", y = "2"))))
        assertEquals(emptyList<ScreenTexts.Use>(), ScreenTexts.uses(point))
        assertFalse(ScreenApps.hasScreenSteps(point))
    }

    @Test
    fun `apps that decide what is allowed or installed are off limits, settings are not`() {
        listOf(
            "com.google.android.permissioncontroller", "com.android.packageinstaller", "com.android.vending",
            "com.android.systemui", "com.adsf.nexflow", "com.adsf.nexflow.uitest",
        ).forEach { assertTrue(ScreenApps.isOffLimits(it), it) }
        listOf("com.android.settings", "com.adsf.nexflowers", "com.example.bank").forEach { assertFalse(ScreenApps.isOffLimits(it), it) }
        assertTrue(ScreenApps.isSettings("com.android.settings"))
        assertEquals(setOf("com.android.settings"), ScreenApps.used(wifiShare()))
    }
}
