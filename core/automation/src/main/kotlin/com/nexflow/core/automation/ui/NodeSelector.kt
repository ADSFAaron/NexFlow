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

/** One locator's hits on a screen; null when it cannot be evaluated there. */
data class LocatorProbe(val matches: List<UiNode>?)

/**
 * A target checked against one screen: each locator's hits in trial order, the outcome a run
 * would get, and the element it would act on (the clickable row for a label inside it).
 */
data class TargetProbe(val locators: List<LocatorProbe>, val result: UiResult<NodeMatch>, val acted: UiNode?)

object NodeSelector {
    fun resolve(
        snapshot: ScreenSnapshot,
        target: TargetSpec,
        include: (UiNode) -> Boolean = { true },
    ): UiResult<NodeMatch> {
        val primary = target.primary
        val matcher = TreeMatcher(snapshot)
        var failure = UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
        for (locator in listOf(primary) + target.alternatives) {
            if (locator.packageName != snapshot.identity.packageName || locator.window != primary.window) {
                return UiResult.Failed(UiFailure.WRONG_WINDOW)
            }

            val node = locator as? Locator.Node
            if (node == null || node.window != WindowKind.APP) continue
            if (!node.supportsWindow(snapshot.identity.packageName)) return UiResult.Failed(UiFailure.WRONG_WINDOW)
            if (!matcher.canEvaluate(node)) return UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)

            val matches = snapshot.nodes.filter { include(it) && matcher.matches(it, node) }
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

    /**
     * What each of [target]'s locators finds on [snapshot], and what a run would act on: for a
     * preview that shows why a step would pass, wait, or stop. [LocatorProbe.matches] is null
     * for a locator this matcher cannot evaluate here (another window, OCR, image).
     */
    fun probe(snapshot: ScreenSnapshot, target: TargetSpec, allowClickableAncestor: Boolean): TargetProbe {
        val matcher = TreeMatcher(snapshot)
        val locators = (listOf(target.primary) + target.alternatives).map { locator ->
            val node = locator as? Locator.Node
            val evaluable = node != null && node.window == WindowKind.APP &&
                node.supportsWindow(snapshot.identity.packageName) && matcher.canEvaluate(node)
            LocatorProbe(if (evaluable) snapshot.nodes.filter { matcher.matches(it, node) } else null)
        }
        val result = resolve(snapshot, target)
        val acted = (result as? UiResult.Available)?.value?.node
            ?.let { clickTarget(snapshot, it, allowClickableAncestor) }
        return TargetProbe(locators, result, acted)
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

    private class TreeMatcher(private val snapshot: ScreenSnapshot) {
        private val byPath by lazy { snapshot.nodes.associateBy(UiNode::path) }
        private val children by lazy {
            snapshot.nodes.asSequence().filter { it.path.isNotEmpty() }.groupBy { it.path.dropLast(1) }
        }
        private val regions = HashMap<Locator.Node, UiBounds>()
        private val matched = HashMap<Pair<List<Int>, Locator.Node>, Boolean>()

        fun canEvaluate(selector: Locator.Node): Boolean {
            selector.within?.let { region ->
                val content = snapshot.identity.contentBounds ?: return false
                regions[selector] = CoordinateMapper.contentRegion(region, content) ?: return false
            }
            return (selector.ancestor?.let(::canEvaluate) != false) &&
                (selector.descendant?.let(::canEvaluate) != false)
        }

        fun matches(node: UiNode, selector: Locator.Node): Boolean {
            if (!node.matchesFields(selector) || regions[selector]?.contains(node.bounds) == false) return false
            val ancestor = selector.ancestor
            val descendant = selector.descendant
            if (ancestor == null && descendant == null) return true
            return matched.getOrPut(node.path to selector) {
                (ancestor == null || (node.path.lastIndex downTo 0).any { depth ->
                    byPath[node.path.take(depth)]?.let { matches(it, ancestor) } == true
                }) && (descendant == null || hasDescendant(node, descendant))
            }
        }

        private fun hasDescendant(node: UiNode, selector: Locator.Node): Boolean =
            children[node.path].orEmpty().any { matches(it, selector) || hasDescendant(it, selector) }
    }

    private fun UiNode.matchesFields(selector: Locator.Node): Boolean =
        (selector.resourceId == null || selector.resourceId == resourceId) &&
            (selector.className == null || selector.className == className) &&
            (selector.visible == null || selector.visible == visible) &&
            (selector.enabled == null || selector.enabled == enabled) &&
            (selector.clickable == null || selector.clickable == clickable) &&
            (selector.checked == null || selector.checked == checked) &&
            matchesText(text, selector.text) &&
            matchesText(contentDescription, selector.contentDescription)

    private fun Locator.Node.supportsWindow(packageName: String, depth: Int = 0): Boolean =
        depth <= 4 && this.packageName == packageName && window == WindowKind.APP &&
            ancestor?.supportsWindow(packageName, depth + 1) != false &&
            descendant?.supportsWindow(packageName, depth + 1) != false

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
