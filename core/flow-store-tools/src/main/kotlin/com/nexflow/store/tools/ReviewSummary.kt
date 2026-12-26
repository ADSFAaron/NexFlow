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

import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.ScreenApps
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a reviewer needs to read before letting a flow into the store: every trigger and its filters,
 * every condition, every step's settings. It is read from the files rather than from a dry run,
 * which only takes one branch.
 *
 * Markdown for a job summary. Everything in it was written by whoever opened the pull request, so
 * it all sits inside code fences, and anything that could close one or hide from the reader is
 * spelled out as an escape.
 */
object ReviewSummary {

    /** A flow to show, with the version it replaces when there is one. */
    data class Entry(val slug: String, val meta: StoreMeta, val flow: FlowJson, val previousVersion: Int? = null)

    /** GitHub refuses a step summary over 1 MiB, and the validation report shares the step. */
    private const val MAX_LENGTH = 900_000

    fun render(entries: List<Entry>): String {
        val out = StringBuilder(
            "## What these flows do\n\n" +
                "Read from the files, so every branch is here. Text is quoted as written.\n",
        )
        entries.forEach { entry ->
            val block = "\n```text\n" + flow(entry) + "```\n"
            out.append(
                if (out.length + block.length <= MAX_LENGTH) block
                else "\n```text\nflow: ${name(entry.slug)}\nTOO LONG TO SHOW HERE: read its flow.json and meta.json\n```\n",
            )
        }
        return out.toString()
    }

    private fun flow(entry: Entry): String = buildString {
        val (slug, meta, flow) = entry
        val setup = meta.setup.associateBy { Triple(it.target.kind, it.target.item, it.target.key) }

        appendLine("flow: ${name(slug)}")
        appendLine("version: " + (entry.previousVersion?.let { "$it -> " } ?: "new, ") + meta.version)
        appendLine("name in flow.json: ${quote(flow.name)}")
        if (flow.description.isNotEmpty()) appendLine("description in flow.json: ${quote(flow.description)}")
        meta.languages.forEach { (lang, text) ->
            appendLine("title[${name(lang)}]: ${quote(text.title)}")
            appendLine("description[${name(lang)}]: ${quote(text.description)}")
        }
        meta.changelog.forEach { (lang, text) -> appendLine("changelog[${name(lang)}]: ${quote(text)}") }

        if (meta.setup.isNotEmpty()) {
            appendLine("\nfilled in at install:")
            meta.setup.forEach { appendLine("  ${setupLine(it)}") }
        }

        if (ScreenApps.hasScreenSteps(flow)) {
            appendLine("\nCONTROLS THE SCREEN of: " + flow.execution?.allowedPackages.orEmpty().joinToString { app ->
                name(app) + if (ScreenApps.isSettings(app)) " (SYSTEM SETTINGS)" else ""
            })
            if (ScreenApps.startsByItself(flow)) {
                appendLine("  STARTS BY ITSELF: " + flow.triggers.filter { it.type != "MANUAL" }.joinToString { name(it.type) })
            }
            meta.testedOn?.let { on ->
                appendLine("  tried on: " + listOfNotNull(on.language, on.android?.let { "Android $it" }, on.brand).joinToString(", ") { quote(it) })
            }
            appendLine("  text on screen, published with the flow (look for names, numbers and addresses):")
            ScreenTexts.texts(flow).forEach { appendLine("    ${quote(it.value)}") }
        }

        fun step(number: Int, heading: String, kind: String, id: String, config: JsonObject) {
            appendLine("  $number. $heading")
            val targets = setup.filterKeys { it.first == kind && it.second == id }.mapKeys { it.key.third }
            (config.keys + targets.keys).sorted().forEach { key ->
                val written = config[key]
                val field = targets[key]
                val shown = when {
                    field == null -> value(written!!)
                    written == null || (written as? JsonPrimitive)?.content.isNullOrEmpty() -> "<setup:${name(field.id)}>"
                    else -> "<setup:${name(field.id)}> over ${value(written)}"
                }
                appendLine("     ${name(key)} = $shown")
            }
        }

        appendLine("\ntriggers (${name(flow.triggerLogic)}):")
        flow.triggers.forEachIndexed { i, t -> step(i + 1, name(t.type), "trigger", t.id, t.config) }

        appendLine("\nconditions:" + if (flow.conditions.isEmpty()) " none" else "")
        flow.conditions.forEachIndexed { i, c ->
            step(i + 1, (if (c.negate) "NOT " else "") + name(c.type), "condition", c.id, c.config)
        }

        appendLine("\nactions, in the order they run:")
        // Ordered as the interpreter orders them, whatever order the file lists them in.
        flow.actions.sortedBy { it.order }.forEachIndexed { i, a ->
            step(i + 1, name(a.type) + if (a.enabled) "" else " (switched off)", "action", a.id, a.config)
            a.policy?.let {
                appendLine("     policy: " + value(StoreJson.json.encodeToJsonElement(ActionPolicy.serializer(), it)))
            }
        }

        if (flow.variables.isNotEmpty()) {
            appendLine("\nvariables:")
            flow.variables.forEach { v ->
                appendLine(
                    "  ${quote(v.name)} (${name(v.type)}) = ${value(v.defaultValue)}" +
                        (if (v.askOnRun) " (asked on each manual run: ${quote(v.prompt.orEmpty())})" else ""),
                )
            }
        }
        if (flow.globalVariables.isNotEmpty()) {
            appendLine("\nglobal variables:")
            flow.globalVariables.forEach { appendLine("  ${quote(it.name)} (${name(it.type)}) = ${quote(it.defaultValue)}") }
        }
        flow.execution?.takeIf { it != FlowExecution() }?.let {
            appendLine("\nexecution: " + value(StoreJson.json.encodeToJsonElement(FlowExecution.serializer(), it)))
        }
    }

    private fun setupLine(field: SetupField): String {
        val labels = field.label.entries.joinToString(", ") { "${name(it.key)} ${quote(it.value)}" }
        val flags = listOfNotNull("secret".takeIf { field.secret }, "optional".takeIf { field.optional })
        return "<setup:${name(field.id)}> $labels" + if (flags.isEmpty()) "" else flags.joinToString(", ", " (", ")")
    }

    private fun value(element: JsonElement): String = when (element) {
        is JsonPrimitive -> if (element.isString) quote(element.content) else name(element.content)
        is JsonArray -> element.joinToString(", ", "[", "]") { value(it) }
        is JsonObject -> element.entries.joinToString(", ", "{", "}") { "${name(it.key)}: ${value(it.value)}" }
    }

    /** A key, type or number: bare when it is plainly one, quoted when it is anything else. */
    private fun name(text: String): String = if (PLAIN.matches(text)) text else quote(text)

    private fun quote(text: String): String = buildString {
        append('"')
        text.codePoints().forEach { c ->
            when {
                c == '"'.code -> append("\\\"")
                c == '\\'.code -> append("\\\\")
                c == '\n'.code -> append("\\n")
                c == '\r'.code -> append("\\r")
                c == '\t'.code -> append("\\t")
                // A backtick could end the fence; the rest are invisible or reorder what is around them.
                c == '`'.code || c != ' '.code && Character.getType(c).toByte() in HIDDEN -> append("\\u{%04X}".format(c))
                else -> appendCodePoint(c)
            }
        }
        append('"')
    }

    private val PLAIN = Regex("^[A-Za-z0-9_.+-]+$")

    private val HIDDEN = setOf(
        Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.SURROGATE, Character.UNASSIGNED,
        Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR, Character.SPACE_SEPARATOR,
    )
}
