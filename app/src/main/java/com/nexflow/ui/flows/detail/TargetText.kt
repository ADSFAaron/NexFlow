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
package com.nexflow.ui.flows.detail

import android.content.Context
import com.nexflow.R
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.data.recordedTarget
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Screen steps in words, for the step list and the target editor: "Wait for “Wi‑Fi” to appear"
 * instead of a JSON dialog. Every locator kind has a reading, so no step shows up blank.
 */
internal object TargetText {
    private const val MAX = 40

    fun locator(context: Context, locator: Locator): String = when (locator) {
        is Locator.Node -> node(context, locator)
        is Locator.Ocr -> context.getString(R.string.tgt_ocr, match(context, locator.text))
        is Locator.Image -> context.getString(R.string.tgt_image)
        is Locator.Point -> context.getString(R.string.tgt_point, fraction(locator.x), fraction(locator.y))
    }

    /** The first locator, and what is tried when it finds nothing. */
    fun target(context: Context, target: TargetSpec): String = sentence(context, target) { it }

    /**
     * [phrase] wraps the first locator only, so the fallback trails the whole sentence —
     * "Wait for “A” to appear; if not found, “B”", not "Wait for “A”; if not found, “B” to appear".
     */
    private fun sentence(context: Context, target: TargetSpec, phrase: (String) -> String): String {
        val first = phrase(locator(context, target.primary))
        val fallback = target.alternatives.firstOrNull() ?: return first
        val text = context.getString(R.string.tgt_fallback, first, locator(context, fallback))
        val more = target.alternatives.size - 1
        return if (more > 0) context.getString(R.string.tgt_more, text, more) else text
    }

    /** One line for a screen step's row; null for steps that are not about a screen element. */
    fun step(context: Context, action: Action): String? = when (action.type) {
        ActionType.UI_WAIT, ActionType.UI_ASSERT -> waitFor(context, action.policy?.preconditions.orEmpty())
        ActionType.UI_SET_CHECKED -> action.recordedTarget()?.let { target ->
            val on = action.configJson["checked"]?.jsonPrimitive?.booleanOrNull
            val state = context.getString(if (on == false) R.string.opt_off else R.string.opt_on)
            "${target(context, target)} → $state"
        }
        ActionType.UI_SET_TEXT -> action.recordedTarget()?.let { target ->
            val text = action.configJson["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            "${target(context, target)} ← ${clip(text)}"
        }
        ActionType.UI_TAP, ActionType.UI_LONG_PRESS, ActionType.UI_SCROLL_TO, ActionType.UI_QUERY ->
            action.recordedTarget()?.let { target(context, it) }
        else -> null
    }

    /**
     * What a wait is waiting for. A recorded wait checks the app first and its target last; the
     * target is what tells waits apart, so it leads and the rest is counted.
     */
    fun waitFor(context: Context, predicates: List<UiPredicate>): String? {
        val main = predicates.lastOrNull { it is UiPredicate.ForTarget } ?: predicates.lastOrNull() ?: return null
        val text = predicate(context, main)
        val others = predicates.count { it != main && it !is UiPredicate.AppForeground }
        return if (others > 0) context.getString(R.string.tgt_more, text, others) else text
    }

    private fun predicate(context: Context, predicate: UiPredicate): String = when (predicate) {
        is UiPredicate.TargetPresent ->
            sentence(context, predicate.target) { context.getString(R.string.tgt_wait_present, it) }
        is UiPredicate.TargetAbsent ->
            sentence(context, predicate.target) { context.getString(R.string.tgt_wait_absent, it) }
        is UiPredicate.TargetEnabled ->
            sentence(context, predicate.target) { context.getString(R.string.tgt_wait_enabled, it) }
        is UiPredicate.TextEquals -> sentence(context, predicate.target) {
            context.getString(R.string.tgt_wait_text, it, clip(predicate.value))
        }
        is UiPredicate.CheckedEquals -> sentence(context, predicate.target) {
            context.getString(
                R.string.tgt_wait_checked, it,
                context.getString(if (predicate.value) R.string.opt_on else R.string.opt_off),
            )
        }
        is UiPredicate.AppForeground -> context.getString(R.string.tgt_wait_app, appName(context, predicate.packageName))
        UiPredicate.ScreenUnlocked -> context.getString(R.string.tgt_wait_unlocked)
        is UiPredicate.RegionStable -> context.getString(R.string.tgt_wait_stable)
    }

    private fun node(context: Context, node: Locator.Node): String {
        // The label is what a person recognises; an ID only names the element when nothing else does.
        val own = node.text?.let { match(context, it) } ?: node.contentDescription?.let { match(context, it) }
        node.descendant?.let { inner ->
            val label = own ?: node(context, inner)
            return context.getString(R.string.tgt_item_with, label)
        }
        node.ancestor?.let { row ->
            if (own == null) return context.getString(R.string.tgt_control_in, rowLabel(context, row))
        }
        return own ?: node.resourceId?.let { context.getString(R.string.tgt_id, it.substringAfterLast('/')) }
            ?: context.getString(R.string.tgt_unnamed)
    }

    /** A switch's row is located by the label inside it: name the label, not the row. */
    private fun rowLabel(context: Context, row: Locator.Node): String =
        row.text?.let { match(context, it) } ?: row.descendant?.let { node(context, it) } ?: node(context, row)

    private fun match(context: Context, match: TextMatch): String {
        val value = clip(match.value)
        return when (match.mode) {
            TextMatchMode.EXACT -> context.getString(R.string.tgt_text, value)
            TextMatchMode.STARTS_WITH -> context.getString(R.string.tgt_text_starts, value)
            TextMatchMode.CONTAINS -> context.getString(R.string.tgt_text_contains, value)
        }
    }

    private fun appName(context: Context, packageName: String): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrDefault(packageName)

    private fun clip(text: String) = if (text.length <= MAX) text else text.take(MAX - 1) + "…"

    private fun fraction(value: Double) = String.format(java.util.Locale.ROOT, "%.2f", value)
}
