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
package com.nexflow.core.automation.ui

import com.nexflow.core.flowschema.GesturePoint
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.RecordedNode
import com.nexflow.core.flowschema.RecordingFlowBuilder
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.SourceGeometry
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NodeSelectorTest {
    private val packageName = "com.nexflow.fixture"
    private val centered = UiBounds(0, 0, 10, 10)

    @Test
    fun `an ambiguous primary never reaches its alternative`() {
        val first = node(listOf(0), "primary-1")
        val second = node(listOf(1), "primary-2")
        val target = TargetSpec(
            primary = Locator.Node(packageName, text = TextMatch(TextMatchMode.EXACT, "Confirm")),
            alternatives = listOf(Locator.Node(packageName, resourceId = "alternate")),
        )
        val snapshot = screen(first, second, node(listOf(2), "alternate", text = "Submit"))
        assertEquals(UiResult.Failed(UiFailure.AMBIGUOUS, 2), NodeSelector.resolve(snapshot, target))
    }

    @Test
    fun `a missing primary falls back within the same guarded window`() {
        val candidate = node(listOf(0), "alternate")
        val target = TargetSpec(
            primary = Locator.Node(packageName, resourceId = "missing"),
            alternatives = listOf(Locator.Node(packageName, resourceId = "alternate")),
        )
        assertEquals(
            UiResult.Available(NodeMatch(candidate, 1, 0)),
            NodeSelector.resolve(screen(candidate), target),
        )
        val foreign = target.copy(alternatives = listOf(Locator.Node("com.example.other", resourceId = "alternate")))
        assertEquals(UiResult.Failed(UiFailure.WRONG_WINDOW), NodeSelector.resolve(screen(candidate), foreign))
    }

    @Test
    fun `occurrence orders candidates by their current bounds`() {
        val bottom = node(listOf(0), "bottom").copy(bounds = UiBounds(0, 10, 10, 20))
        val top = node(listOf(1), "top")
        val target = TargetSpec(Locator.Node(packageName, text = TextMatch(TextMatchMode.EXACT, "Confirm")), occurrence = 0)
        assertEquals(
            UiResult.Available(NodeMatch(top, 2, 0)),
            NodeSelector.resolve(screen(bottom, top), target),
        )
    }

    @Test
    fun `clickable ancestor must be explicitly allowed and enabled`() {
        val parent = node(listOf(0), "parent")
        val text = node(listOf(0, 0), "label").copy(clickable = false)
        val snapshot = screen(parent, text)
        assertNull(NodeSelector.clickTarget(snapshot, text, false))
        assertEquals(parent, NodeSelector.clickTarget(snapshot, text, true))
        assertNull(NodeSelector.clickTarget(screen(parent.copy(enabled = false), text), text, true))
    }

    @Test
    fun `relationships and region must all match within the guarded window`() {
        val container = node(listOf(0), "list")
        val inside = node(listOf(0, 0), "entry").copy(bounds = UiBounds(10, 10, 15, 15))
        val marker = node(listOf(0, 0, 0), "marker")
        val outside = node(listOf(0, 1), "entry").copy(bounds = UiBounds(2, 2, 8, 8))
        val snapshot = screen(container, inside, marker, outside)
        val inWindow = snapshot.copy(identity = snapshot.identity.copy(contentBounds = UiBounds(0, 0, 20, 20)))
        val target = TargetSpec(Locator.Node(
            packageName, resourceId = "entry",
            ancestor = Locator.Node(packageName, resourceId = "list"),
            descendant = Locator.Node(packageName, resourceId = "marker"),
            within = Region(0.5, 0.5, 1.0, 1.0),
        ))
        assertEquals(UiResult.Available(NodeMatch(inside, 1, 0)), NodeSelector.resolve(inWindow, target))
        assertEquals(UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR), NodeSelector.resolve(snapshot, target))
    }

    @Test
    fun `a recorded settings row finds that one row among rows sharing an id`() {
        // Settings: every row's title is android:id/title; the tap lands on the row, not the title.
        val rows = listOf("Internet", "Hotspot", "Bluetooth").flatMapIndexed { i, title ->
            listOf(
                node(listOf(i), "", text = "").copy(text = null),
                node(listOf(i, 0), "android:id/title", text = title).copy(clickable = false),
            )
        }
        val snapshot = screen(*rows.toTypedArray())
        val idOnly = TargetSpec(Locator.Node(packageName, resourceId = "android:id/title"))
        assertEquals(UiResult.Failed(UiFailure.AMBIGUOUS, 3), NodeSelector.resolve(snapshot, idOnly))

        // What the recorder produces for a tap on the Hotspot row: no id or label of its own.
        val recorded = RecordingFlowBuilder.target(
            packageName, RecordedNode(className = "android.widget.LinearLayout", childText = "Hotspot"), editable = false,
        )!!
        val match = NodeSelector.resolve(snapshot, recorded) as UiResult.Available
        assertEquals("Hotspot", match.value.node.text)
        assertEquals(snapshot.nodes[2], NodeSelector.clickTarget(snapshot, match.value.node, allowClickableAncestor = true))

        // A title tapped directly: its shared id and its text together pick one row.
        val titled = RecordingFlowBuilder.target(
            packageName, RecordedNode(resourceId = "android:id/title", text = "Bluetooth"), editable = false,
        )!!
        assertEquals("Bluetooth", (NodeSelector.resolve(snapshot, titled) as UiResult.Available).value.node.text)
    }

    @Test
    fun `a recorded switch is found by its row's label among switches sharing an id`() {
        // The hotspot page as read on the phone: the main switch bar, and a preference row whose
        // switch is not clickable itself — both switches are android:id/switch_widget.
        val bar = node(listOf(0), "com.android.settings:id/switch_bar", text = "").copy(text = null)
        val barLabel = node(listOf(0, 0), "com.android.settings:id/switch_text", text = "Use Wi-Fi hotspot").copy(clickable = false)
        val barSwitch = node(listOf(0, 1), "android:id/switch_widget", text = "").copy(text = null, checked = false)
        val row = node(listOf(1), "", text = "").copy(text = null)
        val rowTitle = node(listOf(1, 0), "android:id/title", text = "Turn off hotspot automatically").copy(clickable = false)
        val rowSwitch = node(listOf(1, 1), "android:id/switch_widget", text = "").copy(text = null, checked = false, clickable = false)
        val snapshot = screen(bar, barLabel, barSwitch, row, rowTitle, rowSwitch)

        fun recorded(label: String) = RecordingFlowBuilder.switchTarget(
            packageName,
            RecordedNode(resourceId = "android:id/switch_widget", className = "android.widget.Button", rowLabel = label),
        )!!
        assertEquals(barSwitch, (NodeSelector.resolve(snapshot, recorded("Use Wi-Fi hotspot")) as UiResult.Available).value.node)
        val auto = (NodeSelector.resolve(snapshot, recorded("Turn off hotspot automatically")) as UiResult.Available).value.node
        assertEquals(rowSwitch, auto)
        // That switch is toggled through its row.
        assertEquals(row, NodeSelector.clickTarget(snapshot, auto, allowClickableAncestor = true))
    }

    @Test
    fun `the connected wi-fi row is found by its status on any network`() {
        // Settings → Internet as read on the phone: the connected network's row describes itself as
        // "name,Connected,signal,security" and holds its name and status as child labels.
        fun internetPage(network: String, status: String, other: String) = screen(
            node(listOf(0), "", text = "").copy(text = null, contentDescription = "$network,$status,Wi-Fi 訊號強度三格。,安全網路"),
            node(listOf(0, 0), "android:id/title", text = network).copy(clickable = false),
            node(listOf(0, 1), "android:id/summary", text = status).copy(clickable = false),
            node(listOf(1), "", text = "").copy(text = null, contentDescription = "$other,已儲存,Wi-Fi 訊號強度一格。,安全網路"),
            node(listOf(1, 0), "android:id/title", text = other).copy(clickable = false),
            node(listOf(1, 1), "android:id/summary", text = "已儲存").copy(clickable = false),
        )
        val recorded = RecordingFlowBuilder.target(
            packageName, RecordedNode(className = "android.widget.LinearLayout", childText = "ADSFHOME", status = "已連線"),
            editable = false,
        )!!

        fun tapped(page: ScreenSnapshot) = (NodeSelector.resolve(page, recorded) as UiResult.Available).value.node
            .let { NodeSelector.clickTarget(page, it, allowClickableAncestor = true) }

        // At home: the network tapped.
        val home = internetPage("ADSFHOME", "已連線", other = "Cafe")
        assertEquals(home.nodes[0], tapped(home))
        // At a friend's: no such network, so the connected one.
        val friend = internetPage("FriendWifi", "已連線", other = "Cafe")
        assertEquals(friend.nodes[0], tapped(friend))
        // Connected without internet is still connected.
        val noInternet = internetPage("FriendWifi", "已連線，但無網際網路", other = "Cafe")
        assertTrue(NodeSelector.resolve(noInternet, recorded) is UiResult.Available)
        // Nothing connected and the network not around: fails instead of tapping another network.
        val offline = internetPage("Library", "已儲存", other = "Cafe")
        assertEquals(UiFailure.NOT_FOUND, (NodeSelector.resolve(offline, recorded) as UiResult.Failed).reason)
    }

    @Test
    fun `a probe reports each locator's hits and what a run would act on`() {
        val rowA = node(listOf(0), "", text = "").copy(text = null)
        val titleA = node(listOf(0, 0), "android:id/title", text = "Home").copy(clickable = false)
        val statusA = node(listOf(0, 1), "android:id/summary", text = "Saved").copy(clickable = false)
        val rowB = node(listOf(1), "", text = "").copy(text = null)
        val titleB = node(listOf(1, 0), "android:id/title", text = "Cafe").copy(clickable = false)
        val statusB = node(listOf(1, 1), "android:id/summary", text = "Saved").copy(clickable = false)
        val page = screen(rowA, titleA, statusA, rowB, titleB, statusB)
        val name = Locator.Node(packageName, text = TextMatch(TextMatchMode.EXACT, "Office"))
        val status = Locator.Node(packageName, text = TextMatch(TextMatchMode.STARTS_WITH, "Saved"))
        val cafe = Locator.Node(packageName, text = TextMatch(TextMatchMode.EXACT, "Cafe"))

        // Name absent, status on two rows: the run stops as ambiguous, and both are reported.
        val ambiguous = NodeSelector.probe(page, TargetSpec(name, listOf(status, cafe)), allowClickableAncestor = true)
        assertEquals(listOf(emptyList(), listOf(statusA, statusB), listOf(titleB)), ambiguous.locators.map { it.matches })
        assertEquals(UiFailure.AMBIGUOUS, (ambiguous.result as UiResult.Failed).reason)
        assertNull(ambiguous.acted)

        // A unique fallback: the run acts on the clickable row holding the label.
        val found = NodeSelector.probe(page, TargetSpec(name, listOf(cafe)), allowClickableAncestor = true)
        assertEquals(rowB, found.acted)
        // Another app's locator cannot be evaluated on this screen.
        val elsewhere = Locator.Node("other.app", text = TextMatch(TextMatchMode.EXACT, "Cafe"))
        assertNull(NodeSelector.probe(page, TargetSpec(cafe, listOf(elsewhere)), true).locators[1].matches)
    }

    @Test
    fun `coordinate mapping uses the provided content and rejects a changed recording orientation`() {
        val viewport = UiBounds(100, 250, 500, 850)
        val region = CoordinateMapper.contentRegion(Region(0.25, 0.25, 1.0, 1.0), viewport)
        assertEquals(UiBounds(200, 400, 500, 850), region)
        assertEquals(GesturePoint(499.0, 849.0), CoordinateMapper.contentPoint(GesturePoint(1.0, 1.0), viewport))
        val source = SourceGeometry(200, 300, 90)
        assertEquals(GesturePoint(300.0, 550.0), CoordinateMapper.capturedPoint(
            GesturePoint(100.0, 150.0), source, 90, 0, viewport,
        ))
        assertNull(CoordinateMapper.capturedPoint(GesturePoint(10.0, 10.0), source, 0, 0, viewport))
        assertNull(CoordinateMapper.capturedPoint(GesturePoint(10.0, 10.0), source, 90, 1, viewport))
        assertNull(CoordinateMapper.capturedPoint(GesturePoint(10.0, 10.0), source, 90, 0, UiBounds(0, 0, 500, 600)))
    }

    private fun screen(vararg nodes: UiNode) =
        ScreenSnapshot(ScreenIdentity(1, 0, 1, packageName, 0, 0, centered), 0, nodes.toList())

    private fun node(path: List<Int>, id: String, text: String = "Confirm") = UiNode(
        path, id, text, null, "android.widget.Button", centered, visible = true,
        enabled = true, clickable = true, checked = null,
    )
}
