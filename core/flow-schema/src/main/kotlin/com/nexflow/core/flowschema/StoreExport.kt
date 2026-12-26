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
        /** Not personal in itself, only worth a look, so the store also takes it as it is. */
        val mayStay: Boolean = false,
    ) {
        val target: SetupField.Target get() = SetupField.Target(kind, item, key)
    }

    /**
     * What to do with one [Candidate]. [moveToSetup] = false leaves the value in the flow, which
     * `validate` will then refuse; the wizard shows that, so the author sees why.
     */
    data class Choice(val moveToSetup: Boolean = true, val secret: Boolean = false, val label: String? = null)

    /** What to do with one text of the flow's screen steps; see [ScreenTexts.texts]. */
    enum class ScreenText {
        /** Published as it is: a label of the app, the same for everyone. */
        PUBLIC,

        /** The installer fills it in. */
        ASK,

        /** Left out: what it named is found by the alternatives recorded beside it. */
        REMOVE,
    }

    data class ScreenChoice(val what: ScreenText, val secret: Boolean = false, val label: String? = null)

    /** For whoever does not choose, as the CLI does not: drops what is most likely the author's own. */
    fun defaultScreenChoice(text: ScreenTexts.Text): ScreenChoice =
        ScreenChoice(if (text.likelyPersonal) ScreenText.REMOVE else ScreenText.PUBLIC)

    /** What the installer is asked for a field, until the author words it better: the key, spaced out. */
    fun defaultLabel(key: String): String = key.replace('_', ' ').replaceFirstChar(Char::uppercase)

    /** Every personal, non-empty value in [export], in the order [fromExport] numbers them. */
    fun candidates(export: FlowJson): List<Candidate> {
        val found = mutableListOf<Candidate>()
        val screenApps = ScreenApps.used(export)
        fun scan(kind: String, item: String, type: String, config: JsonObject) {
            config.forEach { (key, value) ->
                val text = textOf(value)
                val asks = asks(type, key, text, screenApps)
                if (asks != Asks.NOTHING) {
                    found += Candidate(
                        kind, item, key, text, type,
                        secretByDefault = key in SECRET_KEYS, mayStay = asks == Asks.LOOK,
                    )
                }
            }
        }
        export.triggers.forEach { scan("trigger", it.id, it.type, it.config) }
        export.conditions.forEach { scan("condition", it.id, it.type, it.config) }
        export.actions.forEach { scan("action", it.id, it.type, it.config) }
        return found
    }

    private enum class Asks { NOTHING, LOOK, CLEAR }

    /** What a config value needs from the author before it is published. */
    private fun asks(type: String, key: String, text: String, screenApps: Set<String>): Asks = when {
        text.isBlank() -> Asks.NOTHING
        // The app the screen steps act in: they could not work in another one, so it is not a choice.
        type == "OPEN_APP" && key == "package_name" && text in screenApps -> Asks.NOTHING
        FieldPolicy.isPersonal(key) -> Asks.CLEAR
        // A recording opens the page it started on, whose address may say who was looking at it.
        type == "OPEN_URL" && key == "url" && screenApps.isNotEmpty() -> Asks.LOOK
        else -> Asks.NOTHING
    }

    /**
     * @param choices what to do with each candidate, by its [Candidate.target]; one not mentioned
     *   is moved to setup and secret only where [Candidate.secretByDefault] says so. One that
     *   [Candidate.mayStay] is moved only when it carries more than a plain address.
     * @param screenChoices what to do with each text of the screen steps; one not mentioned gets
     *   [defaultScreenChoice]. One that cannot be left out is asked of the installer instead, never published.
     */
    fun fromExport(
        export: FlowJson,
        slug: String,
        language: String,
        choices: Map<SetupField.Target, Choice> = emptyMap(),
        title: String = export.name,
        description: String = export.description,
        tags: List<String> = export.tags,
        screenChoices: Map<String, ScreenChoice> = emptyMap(),
        testedOn: StoreMeta.TestedOn? = null,
    ): Submission {
        val setup = mutableListOf<SetupField>()
        val used = mutableMapOf<String, Int>()

        val screenApps = ScreenApps.used(export)

        fun newId(key: String): String {
            val n = (used[key] ?: 0) + 1
            used[key] = n
            return if (n == 1) key else "${key}_$n"
        }

        fun strip(kind: String, item: String, type: String, config: JsonObject): JsonObject = JsonObject(
            config.mapValues { (key, value) ->
                val text = textOf(value)
                val asks = asks(type, key, text, screenApps)
                if (asks == Asks.NOTHING) return@mapValues value
                val target = SetupField.Target(kind, item, key)
                val choice = choices[target]
                    ?: Choice(moveToSetup = asks == Asks.CLEAR || text.any { it in "?#@" }, secret = key in SECRET_KEYS)
                if (!choice.moveToSetup) return@mapValues value
                setup += SetupField(
                    id = newId(key),
                    target = target,
                    label = mapOf(language to (choice.label?.trim()?.takeIf { it.isNotEmpty() } ?: defaultLabel(key))),
                    secret = choice.secret,
                )
                JsonPrimitive("")
            },
        )

        val stripped = export.copy(
            enabled = false,
            author = null,
            triggers = export.triggers.map { it.copy(config = strip("trigger", it.id, it.type, it.config)) },
            conditions = export.conditions.map { it.copy(config = strip("condition", it.id, it.type, it.config)) },
            actions = export.actions.map { it.copy(config = strip("action", it.id, it.type, it.config), origin = null) },
            // What the author last answered; the installer is asked afresh.
            variables = export.variables.map { if (it.askOnRun && it.type == "STRING") it.copy(defaultValue = JsonPrimitive("")) else it },
            // Where and how a flow was made is the author's own.
            source = null,
            // So is an app it was tried on. Only those the steps act in are part of the flow.
            execution = export.execution?.let { execution ->
                execution.copy(
                    allowedPackages = execution.allowedPackages.filter { it in screenApps }
                        .ifEmpty { execution.allowedPackages.takeIf { ScreenApps.hasScreenSteps(export) }.orEmpty() },
                )
            },
        )

        val texts = ScreenTexts.texts(stripped)
        val decided = texts.associate { it.value to (screenChoices[it.value] ?: defaultScreenChoice(it)) }
        val removed = decided.filterValues { it.what == ScreenText.REMOVE }.keys
        val reduced = if (removed.isEmpty()) stripped else ScreenTexts.without(stripped, removed)
        val asked = decided.filterValues { it.what == ScreenText.ASK || it.what == ScreenText.REMOVE && reduced == null }
        // Leaving one text out can take another with it, and a question nothing uses is refused.
        val still = ScreenTexts.uses(reduced ?: stripped).map { it.value }.toSet()
        val placeholders = asked.filterKeys { it in still }.mapValues { (_, choice) ->
            val id = newId(SCREEN_TEXT_ID)
            setup += SetupField(
                id = id,
                target = SetupField.Target.screenText(id),
                label = mapOf(language to (choice.label?.trim()?.takeIf { it.isNotEmpty() } ?: SCREEN_TEXT_LABEL)),
                secret = choice.secret,
            )
            ScreenTexts.placeholder(id)
        }
        val flow = ScreenTexts.replace(reduced ?: stripped, placeholders)

        val meta = StoreMeta(
            slug = slug,
            version = 1,
            languages = mapOf(language to StoreMeta.Text(title.take(60), description)),
            tags = tags,
            setup = setup,
            testedOn = testedOn.takeIf { ScreenApps.hasScreenSteps(flow) },
        )
        return Submission(meta, flow)
    }

    private fun textOf(value: kotlinx.serialization.json.JsonElement): String =
        (value as? JsonPrimitive)?.contentOrNull ?: value.toString()

    private val SECRET_KEYS = FieldPolicy.SECRET

    private const val SCREEN_TEXT_ID = "screen_text"
    const val SCREEN_TEXT_LABEL = "Text on screen"
}
