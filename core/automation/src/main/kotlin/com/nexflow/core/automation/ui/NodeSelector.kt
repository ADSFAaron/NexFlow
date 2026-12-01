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

import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.WindowKind

data class NodeMatch(val node: UiNode, val candidateCount: Int, val occurrence: Int)

object NodeSelector {
    fun resolve(snapshot: ScreenSnapshot, target: TargetSpec): UiResult<NodeMatch> {
        val primary = target.primary
        var failure = UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
        for (locator in listOf(primary) + target.alternatives) {
            if (locator.packageName != snapshot.identity.packageName || locator.window != primary.window) {
                return UiResult.Failed(UiFailure.WRONG_WINDOW)
            }

            val node = locator as? Locator.Node
            if (node == null || node.window != WindowKind.APP ||
                node.ancestor != null || node.descendant != null || node.within != null
            ) continue

            val matches = snapshot.nodes.filter { it.matches(node) }
            if (matches.isEmpty()) {
                failure = UiResult.Failed(UiFailure.NOT_FOUND, 0)
                continue
            }
            if (matches.size > 1 && target.occurrence == null) {
                return UiResult.Failed(UiFailure.AMBIGUOUS, matches.size)
            }

            val occurrence = target.occurrence ?: 0
            val ordered = matches.sortedWith(compareBy({ it.bounds.top }, { it.bounds.left },
                { it.bounds.bottom }, { it.bounds.right }))
            val selected = ordered.getOrNull(occurrence)
            if (selected != null) return UiResult.Available(NodeMatch(selected, matches.size, occurrence))
            failure = UiResult.Failed(UiFailure.NOT_FOUND, matches.size)
        }
        return failure
    }

    fun clickTarget(snapshot: ScreenSnapshot, node: UiNode, allowClickableAncestor: Boolean): UiNode? {
        if (!node.visible || !node.enabled) return null
        if (node.clickable) return node
        if (!allowClickableAncestor) return null
        val byPath = snapshot.nodes.associateBy(UiNode::path)
        for (depth in node.path.lastIndex downTo 0) {
            val ancestor = byPath[node.path.take(depth)] ?: return null
            if (!ancestor.visible || !ancestor.enabled) return null
            if (ancestor.clickable) return ancestor
        }
        return null
    }

    private fun UiNode.matches(selector: Locator.Node): Boolean =
        (selector.resourceId == null || selector.resourceId == resourceId) &&
            (selector.className == null || selector.className == className) &&
            (selector.visible == null || selector.visible == visible) &&
            (selector.enabled == null || selector.enabled == enabled) &&
            (selector.clickable == null || selector.clickable == clickable) &&
            (selector.checked == null || selector.checked == checked) &&
            matchesText(text, selector.text) &&
            matchesText(contentDescription, selector.contentDescription)

    private fun matchesText(text: String?, match: TextMatch?): Boolean {
        if (match == null) return true
        if (text == null) return false
        return when (match.mode) {
            TextMatchMode.EXACT -> text == match.value
            TextMatchMode.CONTAINS -> text.contains(match.value)
            TextMatchMode.STARTS_WITH -> text.startsWith(match.value)
        }
    }
}
