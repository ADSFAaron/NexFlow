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
package com.nexflow.smoke

import androidx.annotation.StringRes
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import org.junit.Assert.assertEquals

// What more than one journey does on the way to its own point.

private const val PAGE_EXIT_MS = 1_000L

fun AppUnderTest.firstRun() {
    launch()
    find(text(R.string.onboarding_welcome_title))
    tap(text(R.string.onboarding_next))
    find(text(R.string.onboarding_how_title))
    tap(text(R.string.onboarding_next))
    tap(text(R.string.onboarding_get_started))
    find(text(R.string.flows_title))
}

/** From the flow list to the new flow's own page. */
fun AppUnderTest.createFlow(name: String) {
    tap(described(R.string.flows_open_actions))
    tap(text(R.string.flows_new_flow))
    find(text(R.string.field_name))
    // The name is the field the dialog focuses, the other one is the description.
    find(inputs().focused(true)).text = name
    tap(text(R.string.action_create).enabled(true))
    waitForFlowPage()
}

/** From the flow list to the page of the flow called [name]. */
fun AppUnderTest.openFlow(name: String) {
    tap(text(name))
    waitForFlowPage()
}

/** The list has run buttons too, and is still there while the page slides in. */
private fun AppUnderTest.waitForFlowPage() {
    find(described(R.string.action_back))
    waitUntilGone(described(R.string.flows_open_actions))
}

/** On the flow's own page. */
fun AppUnderTest.runFlow() {
    tap(described(R.string.fd_run_flow))
    // Leaving the page cancels a run in progress.
    waitForIdle()
    find(described(R.string.fd_run_flow))
}

/** Back from a page that has a back button to the one underneath. */
fun AppUnderTest.leavePage() {
    tap(described(R.string.action_back))
    waitUntilGone(described(R.string.action_back))
    waitForPageExit()
}

/** To one of the three pages of the bottom bar. */
fun AppUnderTest.goTo(@StringRes tab: Int) {
    tap(text(tab))
    waitForPageExit()
}

/**
 * A page fades out before it has finished sliding out. Until then it cannot be seen, by us or by the
 * user, but it still takes the taps: "+" on the list used to hit the flow page's share button.
 */
private fun waitForPageExit() = Thread.sleep(PAGE_EXIT_MS)

/** From the flow's own page to the logs. */
fun AppUnderTest.assertLoggedAsSuccess(name: String) {
    leavePage()
    goTo(R.string.nav_logs)
    find(text(name))
    find(described(R.string.log_status_success))
}

/** The switch of the flow called [name] in the flow list. Compose puts its label on a child node. */
fun AppUnderTest.flowSwitch(name: String): BySelector =
    By.pkg(packageName).checkable(true).hasChild(By.desc(string(R.string.flows_flow_switch_desc, name)))

/** From any tab to the flow list, which holds exactly [expected]: each name once, and whether it is on. */
fun AppUnderTest.assertFlows(expected: Map<String, Boolean>) {
    goTo(R.string.nav_flows)
    if (expected.isEmpty()) {
        find(text(R.string.flows_empty_title))
        return
    }
    val actual = expected.keys.associateWith { name -> findAll(flowSwitch(name)).map { it.isChecked } }
    assertEquals(expected.mapValues { listOf(it.value) }, actual)
    assertEquals("flows in the list", expected.size, findAll(described(R.string.fd_run_flow)).size)
}
