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

import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.RecordedNode
import com.nexflow.core.flowschema.RecordedStep
import com.nexflow.core.flowschema.RecordingFlowBuilder
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.UiSetTextConfig
import com.nexflow.core.flowschema.V2Actions
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Recording into an existing flow, and the answers a manual run asks for. */
class RecordingEditsTest {
    private val chrome = "com.android.chrome"
    private var n = 0
    private fun uuid() = "00000000-0000-4000-8000-%012d".format(n++)

    private fun recorded(steps: List<RecordedStep>, taken: Set<String> = emptySet()) =
        RecordingFlowBuilder.build(steps, uuid(), "r", "2026-12-02T08:00:00Z", taken, ::uuid)

    private val parking: Flow = recorded(listOf(
        RecordedStep.Start(chrome, "https://example.com/"),
        RecordedStep.SetText(chrome, RecordedNode(resourceId = "PlateNumber", hint = "輸入車牌號碼"), "ABC-1234"),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "NextButton", text = "下一步")),
    )).toDomain()

    @Test
    fun `a run answer replaces only an asked variable, and only with a valid value`() {
        val flow = parking.copy(variables = parking.variables + com.nexflow.core.automation.model.Variable(
            "count", VariableType.INTEGER, "1", askOnRun = true,
        ))
        val answered = flow.withRunAnswers(mapOf("PlateNumber" to "XYZ-9", "count" to "not a number", "other" to "x"))
        assertEquals("XYZ-9", answered.variables.single { it.name == "PlateNumber" }.defaultValue)
        assertEquals("1", answered.variables.single { it.name == "count" }.defaultValue)
        assertEquals(listOf("PlateNumber", "count"), answered.askedVariables.map { it.name })
    }

    @Test
    fun `the stored form of a recorded flow keeps ask on run and its question`() {
        val stored = kotlinx.serialization.json.Json.encodeToString(parking.variables.map { it.toVariableJson(2) })
        assertTrue("\"ask_on_run\":true" in stored, stored)
        assertTrue("\"prompt\":\"輸入車牌號碼\"" in stored, stored)
    }

    private val threeTaps: Flow = recorded(listOf(
        RecordedStep.Start(chrome, open = false),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "A", text = "Aa")),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "B", text = "Bb")),
        RecordedStep.Tap(chrome, RecordedNode(resourceId = "C", text = "Cc")),
    )).toDomain()

    private fun Flow.taps() = actions.sortedBy { it.order }.filter { it.type == ActionType.UI_TAP }

    private fun Flow.shape() = actions.sortedBy { it.order }.map { it.type }

    private fun Flow.waitTargets() = actions.sortedBy { it.order }.filter { it.type == ActionType.UI_WAIT }
        .map { (it.waitTarget()?.primary as? Locator.Node)?.resourceId }

    @Test
    fun `deleting a recorded step deletes its wait, so no wait is left for a page that never comes`() {
        val middle = threeTaps.taps()[1]
        val edited = threeTaps.withoutStep(middle.id)
        assertEquals(
            listOf(ActionType.UI_WAIT, ActionType.UI_TAP, ActionType.UI_WAIT, ActionType.UI_TAP),
            edited.shape(),
        )
        assertEquals(listOf("A", "C"), edited.waitTargets())
        assertEquals(edited.actions.indices.toList(), edited.actions.sortedBy { it.order }.map { it.order })
    }

    @Test
    fun `a wait whose step before it was deleted stops checking for what that step brought up`() {
        val first = threeTaps.taps().first()
        val edited = threeTaps.withoutStep(first.id)
        val waits = edited.actions.sortedBy { it.order }.filter { it.type == ActionType.UI_WAIT }
        assertEquals(2, waits.size)
        waits.forEach { wait ->
            val kinds = wait.policy!!.preconditions.map { it::class }
            assertTrue(kinds.all { it == UiPredicate.AppForeground::class || it == UiPredicate.TargetPresent::class }, "$kinds")
        }
    }

    @Test
    fun `undoing a delete puts the step and its wait back where they were`() {
        val middle = threeTaps.taps()[1]
        val removed = threeTaps.stepWithGuard(middle.id)
        assertEquals(2, removed.size)
        val restored = threeTaps.withoutStep(middle.id).withSteps(removed)
        assertEquals(threeTaps.shape(), restored.shape())
        assertEquals(threeTaps.waitTargets(), restored.waitTargets())
    }

    @Test
    fun `a wait follows the step it now stands in front of after reordering`() {
        val sorted = threeTaps.actions.sortedBy { it.order }.toMutableList()
        // Move the last tap (C) to the front, leaving every wait in front of a different step.
        sorted.add(0, sorted.removeAt(sorted.lastIndex))
        val reordered = threeTaps.copy(actions = sorted.mapIndexed { i, a -> a.copy(order = i) })
        val edited = reordered.relaxWaitsMovedFrom(threeTaps)
        val ordered = edited.actions.sortedBy { it.order }
        ordered.forEachIndexed { i, action ->
            if (action.type != ActionType.UI_WAIT) return@forEachIndexed
            val next = ordered.getOrNull(i + 1)?.recordedTarget() ?: return@forEachIndexed
            assertEquals(next, action.waitTarget(), "wait at $i")
        }
    }

    @Test
    fun `appended steps follow the last step and keep the flow valid`() {
        val more = recorded(
            listOf(
                RecordedStep.Start(chrome, open = false),
                RecordedStep.Tap(chrome, RecordedNode(resourceId = "PayNext", text = "下一步")),
            ),
            taken = parking.variables.map { it.name }.toSet(),
        )
        val appended = parking.appendRecording(more)
        val orders = appended.actions.sortedBy { it.order }
        assertEquals(parking.actions.size + 2, appended.actions.size)
        assertEquals(listOf(ActionType.UI_WAIT, ActionType.UI_TAP), orders.takeLast(2).map { it.type })
        assertEquals(orders.indices.toList(), orders.map { it.order })
        // Nothing reopened the page.
        assertEquals(1, appended.actions.count { it.type == ActionType.OPEN_URL })
    }

    @Test
    fun `a recorded touch calibrates a pending step and allows its app`() {
        val pending = recorded(listOf(
            RecordedStep.Start("com.example.app"),
            RecordedStep.SetText("com.example.app", RecordedNode(), "x"),
        )).toDomain()
        val step = pending.actions.single { it.type == ActionType.UI_SET_TEXT }
        assertEquals(BindingStatus.NEEDS_BINDING, step.origin?.bindingStatus)

        val target = TargetSpec(Locator.Node("com.example.other", resourceId = "com.example.other:id/name"))
        val bound = pending.bindRecordedTarget(step.id, target)
        val after = bound.actions.single { it.id == step.id }
        assertEquals(BindingStatus.VERIFIED, after.origin?.bindingStatus)
        assertEquals(target, (V2Actions.decode("UI_SET_TEXT", after.configJson, "t") as UiSetTextConfig).target)
        assertTrue("com.example.other" in bound.metadata!!.execution.allowedPackages)
        assertNull(bound.actions.firstOrNull { it.origin?.bindingStatus == BindingStatus.NEEDS_BINDING })
    }

    @Test
    fun `pointing a step elsewhere moves the wait before it, not the other waits`() {
        val sorted = parking.actions.sortedBy { it.order }
        val tap = sorted.single { it.type == ActionType.UI_TAP }
        val waitBefore = sorted[sorted.indexOf(tap) - 1]
        val otherWait = sorted.first { it.type == ActionType.UI_WAIT && it.id != waitBefore.id }
        val old = tap.recordedTarget()!!
        fun Flow.waitTargets(id: String) = actions.single { it.id == id }.policy!!.preconditions
            .filterIsInstance<UiPredicate.TargetPresent>().map { it.target }
        assertTrue(old in parking.waitTargets(waitBefore.id))

        // Found by its label only, with the old ID as a fallback: what the target editor saves.
        val label = Locator.Node(chrome, text = TextMatch(TextMatchMode.EXACT, "下一步"))
        val new = TargetSpec(label, listOf(old.primary))
        for (edited in listOf(parking.bindUiTap(tap.id, new), parking.bindRecordedTarget(tap.id, new))) {
            assertEquals(new, edited.actions.single { it.id == tap.id }.recordedTarget())
            assertTrue(new in edited.waitTargets(waitBefore.id))
            assertTrue(old !in edited.waitTargets(waitBefore.id))
            assertEquals(parking.waitTargets(otherWait.id), edited.waitTargets(otherWait.id))
        }
    }

    @Test
    fun `a wait edited on its own looks for the new element and still checks the app`() {
        val sorted = parking.actions.sortedBy { it.order }
        val tap = sorted.single { it.type == ActionType.UI_TAP }
        val wait = sorted[sorted.indexOf(tap) - 1]
        assertEquals(tap.recordedTarget(), wait.waitTarget())
        assertNull(tap.waitTarget())

        val other = TargetSpec(Locator.Node("com.example.other", text = TextMatch(TextMatchMode.STARTS_WITH, "Next")))
        val edited = parking.retargetWait(wait.id, other)
        val after = edited.actions.single { it.id == wait.id }
        assertEquals(other, after.waitTarget())
        assertEquals(wait.policy!!.preconditions.size, after.policy!!.preconditions.size)
        assertTrue(after.policy!!.preconditions.any { it is UiPredicate.AppForeground })
        assertTrue("com.example.other" in edited.metadata!!.execution.allowedPackages)
        // The tap after it is the user's to change; editing the wait leaves it alone.
        assertEquals(tap.recordedTarget(), edited.actions.single { it.id == tap.id }.recordedTarget())
    }

    @Test
    fun `the target editor saves the ways left switched on, a typed one first`() {
        val name = Locator.Node("s", text = TextMatch(TextMatchMode.EXACT, "ADSFHOME"))
        val status = Locator.Node("s", text = TextMatch(TextMatchMode.STARTS_WITH, "已連線"))
        val typed = Locator.Node("s", resourceId = "s:id/row")
        val choices = listOf(
            com.nexflow.ui.flows.detail.LocatorChoice(name, enabled = false),
            com.nexflow.ui.flows.detail.LocatorChoice(status, enabled = true),
        )
        assertEquals(TargetSpec(status), com.nexflow.ui.flows.detail.editedTarget(choices, null, null))
        assertEquals(TargetSpec(typed, listOf(status), 1), com.nexflow.ui.flows.detail.editedTarget(choices, typed, 1))
        assertNull(com.nexflow.ui.flows.detail.editedTarget(choices.map { it.copy(enabled = false) }, null, null))
    }
}
