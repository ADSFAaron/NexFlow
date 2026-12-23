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

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Turns an ordinary `.flow` export into a flow store submission: the store CLI's `from-export`,
 * and the app's "Submit to the store" wizard (P5).
 *
 * The one judgement it makes is privacy: whatever in the flow identifies its author (their Wi-Fi,
 * a contact's number, an app or a spot on their screen) is cleared and becomes a setup field the
 * installer fills in. Header values are marked secret, since that is where API tokens live.
 * The result still has to pass `validate`; this only gets it most of the way.
 *
 * The wizard lets the author decide per value ([Choice]); the CLI takes the defaults for all of them.
 */
object StoreExport {

    data class Submission(val meta: StoreMeta, val flow: FlowJson)

    /** One value in the flow that identifies its author, and so would be cleared by default. */
    data class Candidate(
        val kind: String,
        val item: String,
        val key: String,
        /** What the author has there now, for the wizard to show. Never leaves the device. */
        val value: String,
        /** Which step it is in, e.g. `WIFI`. */
        val stepType: String,
        val secretByDefault: Boolean,
    ) {
        val target: SetupField.Target get() = SetupField.Target(kind, item, key)
    }

    /**
     * What to do with one [Candidate]. [moveToSetup] = false leaves the value in the flow, which
     * `validate` will then refuse; the wizard shows that, so the author sees why.
     */
    data class Choice(val moveToSetup: Boolean = true, val secret: Boolean = false, val label: String? = null)

    /** What the installer is asked for a field, until the author words it better: the key, spaced out. */
    fun defaultLabel(key: String): String = key.replace('_', ' ').replaceFirstChar(Char::uppercase)

    /** Every personal, non-empty value in [export], in the order [fromExport] numbers them. */
    fun candidates(export: FlowJson): List<Candidate> {
        val found = mutableListOf<Candidate>()
        fun scan(kind: String, item: String, type: String, config: JsonObject) {
            config.forEach { (key, value) ->
                val text = textOf(value)
                if (FieldPolicy.isPersonal(key) && text.isNotBlank()) {
                    found += Candidate(kind, item, key, text, type, secretByDefault = key in SECRET_KEYS)
                }
            }
        }
        export.triggers.forEach { scan("trigger", it.id, it.type, it.config) }
        export.conditions.forEach { scan("condition", it.id, it.type, it.config) }
        export.actions.forEach { scan("action", it.id, it.type, it.config) }
        return found
    }

    /**
     * @param choices what to do with each candidate, by its [Candidate.target]; one not mentioned
     *   is moved to setup and secret only where [Candidate.secretByDefault] says so.
     */
    fun fromExport(
        export: FlowJson,
        slug: String,
        language: String,
        choices: Map<SetupField.Target, Choice> = emptyMap(),
        title: String = export.name,
        description: String = export.description,
        tags: List<String> = export.tags,
    ): Submission {
        val setup = mutableListOf<SetupField>()
        val used = mutableMapOf<String, Int>()

        fun strip(kind: String, item: String, config: JsonObject): JsonObject = JsonObject(
            config.mapValues { (key, value) ->
                val text = textOf(value)
                if (!FieldPolicy.isPersonal(key) || text.isBlank()) return@mapValues value
                val target = SetupField.Target(kind, item, key)
                val choice = choices[target] ?: Choice(secret = key in SECRET_KEYS)
                if (!choice.moveToSetup) return@mapValues value
                val n = (used[key] ?: 0) + 1
                used[key] = n
                setup += SetupField(
                    id = if (n == 1) key else "${key}_$n",
                    target = target,
                    label = mapOf(language to (choice.label?.trim()?.takeIf { it.isNotEmpty() } ?: defaultLabel(key))),
                    secret = choice.secret,
                )
                JsonPrimitive("")
            },
        )

        val flow = export.copy(
            enabled = false,
            author = null,
            triggers = export.triggers.map { it.copy(config = strip("trigger", it.id, it.config)) },
            conditions = export.conditions.map { it.copy(config = strip("condition", it.id, it.config)) },
            actions = export.actions.map { it.copy(config = strip("action", it.id, it.config), origin = null) },
            // Where and how a flow was made, and the apps it was made on, are the author's own.
            source = null,
            execution = export.execution?.copy(allowedPackages = emptyList()),
        )
        val meta = StoreMeta(
            slug = slug,
            version = 1,
            languages = mapOf(language to StoreMeta.Text(title.take(60), description)),
            tags = tags,
            setup = setup,
        )
        return Submission(meta, flow)
    }

    private fun textOf(value: kotlinx.serialization.json.JsonElement): String =
        (value as? JsonPrimitive)?.contentOrNull ?: value.toString()

    private val SECRET_KEYS = FieldPolicy.SECRET
}
