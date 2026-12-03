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

import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RecordingFlowBuilderTest {
    private val chrome = "com.android.chrome"

    private fun build(steps: List<RecordedStep>, taken: Set<String> = emptySet()): FlowJson {
        var n = 0
        return RecordingFlowBuilder.build(steps, "flow", "錄製", "2026-12-02T08:00:00Z", "1.8.0", taken) { "id${n++}" }
    }

    // The parking site as recorded on the phone: web elements expose their HTML ids, and the
    // entry page and the details page both name their button "NextButton".
    private val entryPage = listOf("停車費線上繳", "輸入車號", "下一步", "繳費方式", "上述支付方式，單筆交易上限 5,000 元")
    private val checkPage = listOf("正在執行安全驗證", "驗證您是人類")
    private val detailPage = listOf("停車費線上繳", "停車時間 09:12", "應繳金額 60 元", "停車明細", "下一步")
    private val parking = listOf(
        RecordedStep.Start(chrome, "https://utaggoif.utaggo.com.tw/payment/startpay01/"),
        RecordedStep.SetText(
            chrome,
            RecordedNode(resourceId = "PlateNumber", className = "android.widget.EditText", hint = "輸入車牌號碼"),
            "ABC-1234",
            entryPage,
        ),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "NextButton", text = "下一步"), entryPage),
        RecordedStep.Tap(chrome, RecordedNode(text = "驗證您是人類"), checkPage),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "NextButton", text = "下一步"), detailPage),
    )

    private fun lastWait(flow: FlowJson) = flow.actions.last { it.type == "UI_WAIT" }.policy!!.preconditions

    private fun label(text: String) =
        TargetSpec(Locator.Node(chrome, text = TextMatch(TextMatchMode.EXACT, text)))

    @Test
    fun `a button shared by two pages is pressed only once the new page is showing`() {
        val flow = build(parking)
        // "停車明細" is the first label only the details page has; the ones with digits change per run.
        assertTrue(UiPredicate.TargetPresent(label("停車明細")) in lastWait(flow), "${lastWait(flow)}")
        // The first press of the button needs no page check.
        val firstButtonWait = flow.actions.filter { it.type == "UI_WAIT" }[1].policy!!.preconditions
        assertEquals(2, firstButtonWait.size)
    }

    @Test
    fun `without a check page in between the new page is told from the entry page`() {
        val flow = build(parking.filterNot { it is RecordedStep.Tap && RecordingFlowBuilder.isHumanCheck(it.node) })
        assertTrue(UiPredicate.TargetPresent(label("停車明細")) in lastWait(flow))
    }

    @Test
    fun `when the new page has no stable label of its own the old page's must disappear`() {
        val flow = build(listOf(
            RecordedStep.Start(chrome, "https://example.com/"),
            RecordedStep.Tap(chrome, RecordedNode(resourceId = "Next"), listOf("第一頁", "下一步")),
            RecordedStep.Tap(chrome, RecordedNode(resourceId = "Next"), listOf("金額 60", "下一步")),
        ))
        assertTrue(UiPredicate.TargetAbsent(label("第一頁")) in lastWait(flow))
    }

    @Test
    fun `an unknown screen adds no page check rather than one that could never be met`() {
        val flow = build(listOf(
            RecordedStep.Start(chrome, "https://example.com/"),
            RecordedStep.Tap(chrome, RecordedNode(resourceId = "Next"), listOf("第一頁")),
            RecordedStep.Tap(chrome, RecordedNode(resourceId = "Next")),
        ))
        // App in front and the target: nothing about the page.
        assertEquals(2, lastWait(flow).size)
    }

    @Test
    fun `a recorded web form becomes a flow that passes import validation`() {
        val flow = build(parking)
        val errors = FlowSchemaValidator.validate(flow, flavor = "github", appVersion = "1.8.0", expectedVersion = 2)
            .filter { it.isError }
        assertEquals(emptyList<ValidationError>(), errors)
        assertEquals(
            listOf("OPEN_URL", "UI_WAIT", "UI_SET_TEXT", "UI_WAIT", "UI_TAP", "UI_WAIT", "UI_TAP"),
            flow.actions.map { it.type },
        )
        assertEquals(listOf(chrome), flow.execution?.allowedPackages)
        assertTrue(flow.actions.none { it.origin?.bindingStatus == BindingStatus.NEEDS_BINDING })
    }

    @Test
    fun `typed text becomes a variable asked on each run, with the field's hint as the question`() {
        val flow = build(parking)
        assertEquals(
            listOf(VariableJson("PlateNumber", "STRING", JsonPrimitive("ABC-1234"), askOnRun = true, prompt = "輸入車牌號碼")),
            flow.variables,
        )
        assertEquals(JsonPrimitive("{{PlateNumber}}"), flow.actions[2].config["text"])
    }

    @Test
    fun `a field tapped without typing still becomes a fillable step`() {
        val flow = build(listOf(
            RecordedStep.Start(chrome, "https://example.com/"),
            RecordedStep.SetText(chrome, RecordedNode(resourceId = "PlateNumber"), ""),
        ))
        val errors = FlowSchemaValidator.validate(flow, flavor = "github", appVersion = "1.8.0", expectedVersion = 2)
            .filter { it.isError }
        assertEquals(emptyList<ValidationError>(), errors)
        assertEquals(listOf(VariableJson("PlateNumber", "STRING", JsonPrimitive(""), askOnRun = true)), flow.variables)
        assertEquals(JsonPrimitive("{{PlateNumber}}"), flow.actions.last().config["text"])
    }

    @Test
    fun `ask on run survives a file round trip and is omitted when off`() {
        val flow = build(parking)
        val text = FlowSerializer.encode(flow)
        assertEquals(flow.variables, FlowSerializer.decodeForVersion(text, 2).getOrThrow().variables)
        val plain = VariableJson("x", "STRING", JsonPrimitive(""))
        val encoded = FlowSerializer.encode(flow.copy(variables = listOf(plain)))
        assertTrue("ask_on_run" !in encoded && "prompt" !in encoded)
    }

    @Test
    fun `appended steps do not reopen the page or reuse the flow's variable names`() {
        val flow = build(
            listOf(
                RecordedStep.Start(chrome, "https://example.com/", open = false),
                RecordedStep.SetText(chrome, RecordedNode(resourceId = "PlateNumber"), "XYZ-9"),
            ),
            taken = setOf("PlateNumber"),
        )
        assertEquals(listOf("UI_WAIT", "UI_SET_TEXT"), flow.actions.map { it.type })
        assertEquals(listOf("PlateNumber_1"), flow.variables.map { it.name })
    }

    @Test
    fun `a human verification tap is never replayed and gives the user time instead`() {
        val flow = build(parking)
        assertTrue(flow.actions.none { it.config.toString().contains("人類") })
        val waits = flow.actions.filter { it.type == "UI_WAIT" }.map { it.policy?.timeoutMs }
        assertEquals(
            listOf(RecordingFlowBuilder.WAIT_MS, RecordingFlowBuilder.WAIT_MS, RecordingFlowBuilder.HUMAN_CHECK_WAIT_MS),
            waits,
        )
    }

    @Test
    fun `after verification the flow waits for the widget to clear, not just for the next button`() {
        // Widget and button on the same page: the button exists before the user ticks.
        val flow = build(parking)
        val afterCheck = flow.actions.filter { it.type == "UI_WAIT" }.last().policy!!.preconditions
        val widget = TargetSpec(Locator.Node(chrome, text = TextMatch(TextMatchMode.EXACT, "驗證您是人類")))
        assertTrue(UiPredicate.TargetAbsent(widget) in afterCheck)
        assertTrue(afterCheck.last() is UiPredicate.TargetPresent)
        // Only the step right after the check waits for it.
        val before = flow.actions.filter { it.type == "UI_WAIT" }.first().policy!!.preconditions
        assertTrue(before.none { it is UiPredicate.TargetAbsent })
    }

    @Test
    fun `the label backs up the id and an input is never located by what was typed`() {
        val flow = build(parking)
        val tap = V2Actions.decode("UI_TAP", flow.actions[4].config, "tap") as UiTapConfig
        assertEquals(Locator.Node(chrome, resourceId = "NextButton"), tap.target?.primary)
        assertEquals(listOf(Locator.Node(chrome, text = TextMatch(TextMatchMode.EXACT, "下一步"))), tap.target?.alternatives)

        val noId = build(listOf(
            RecordedStep.Start("com.example.app"),
            RecordedStep.SetText("com.example.app", RecordedNode(text = "secret"), "secret"),
        ))
        assertEquals("OPEN_APP", noId.actions[0].type)
        val set = noId.actions.single { it.type == "UI_SET_TEXT" }
        assertNull(set.config["target"])
        assertEquals(BindingStatus.NEEDS_BINDING, set.origin?.bindingStatus)
    }
}
