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
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.SourceGeometry
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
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
