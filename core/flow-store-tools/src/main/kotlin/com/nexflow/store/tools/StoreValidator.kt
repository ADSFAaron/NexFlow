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

import com.nexflow.core.automation.interpreter.ExpressionEvaluator
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.util.TextMatcher
import com.nexflow.core.flowschema.FieldPolicy
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSchemaValidator
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.ScreenApps
import com.nexflow.core.flowschema.ScreenGestures
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.core.flowschema.WindowKind
import com.nexflow.core.flowschema.isGuardedUiStep
import com.nexflow.core.flowschema.requirementsFor
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Every rule a flow store submission must pass (docs/flow-store/DESIGN.md, P1 `validate`).
 *
 * The threat model is a hostile author: the person who installs a store flow did not write it,
 * and anything a trigger hands the flow (an SMS body, a notification's text, an HTTP reply) comes
 * from a stranger. Stricter than import on purpose: import keeps what it can and warns; the
 * store refuses.
 */
class StoreValidator(
    private val catalog: FlowCatalog,
    /** Slugs in revoked.json: never usable again. */
    private val revokedSlugs: Set<String> = emptySet(),
) {

    /** What [check] found, and what build-index records about a flow that passed. */
    data class Report(
        val findings: List<Finding>,
        val minAppVersion: String,
        val flavors: List<String>,
        val risks: List<String>,
    ) {
        /** The lines the store's CI prints. */
        val problems: List<String> get() = findings.map { it.text }
        val ok: Boolean get() = findings.isEmpty()
    }

    /**
     * Why the store refuses, for what someone submitting from the app can run into. The app words
     * these in its own language; what only a hand-written submission can get wrong has none.
     */
    enum class Reason {
        PERSONAL_DATA, PERSONAL_FROM_VARIABLE, OUTSIDE_DATA, STEP_NOT_TAKEN, FOUND_BY_POSITION,
        OTHER_WINDOW, APP_NOT_NAMED, APP_OFF_LIMITS, TEXT_BUILT, URL_MISSING, URL_NOT_HTTPS,
        URL_HOST_BUILT, URL_USER_INFO, URL_NOT_PUBLIC, CHOICE_FROM_VARIABLE, VARIABLE_NAME_BUILT,
        GLOBAL_UNDECLARED, REGEX_TOO_LONG, REGEX_INVALID, NEEDS_TARGET,
    }

    /**
     * @property text the line the store's CI prints.
     * @property kind `trigger`, `condition` or `action`, with [index] and [type], when one step is at fault.
     * @property detail what the reason is about: an app, a variable, a limit.
     */
    data class Finding(
        val text: String,
        val reason: Reason? = null,
        val kind: String? = null,
        val index: Int? = null,
        val type: String? = null,
        val key: String? = null,
        val detail: String? = null,
    )

    /** One step as the rules see it, whatever its kind. */
    private data class Step(val kind: String, val index: Int, val id: String, val type: String, val config: JsonObject) {
        val where: String get() = "${kind}s[$index] ($type)"

        fun finding(reason: Reason, key: String, message: String, detail: String? = null) =
            Finding("$where.$key: $message", reason, kind, index, type, key, detail)
    }

    private operator fun MutableList<Finding>.plusAssign(text: String) {
        add(Finding(text))
    }

    /**
     * @param folder the name of the flow's directory, which must equal its slug.
     * @param base the same flow on the target branch, when it already exists there.
     */
    fun check(folder: String, meta: StoreMeta, flow: FlowJson, base: Pair<StoreMeta, FlowJson>? = null): Report {
        val problems = mutableListOf<Finding>()
        checkMeta(folder, meta, flow, base, problems)

        FlowSchemaValidator.validate(flow, catalog).forEach { problems += "flow.json ${it.field}: ${it.message}" }

        val steps = flow.triggers.mapIndexed { i, t -> Step("trigger", i, t.id, t.type, t.config) } +
            flow.conditions.mapIndexed { i, c -> Step("condition", i, c.id, c.type, c.config) } +
            flow.actions.mapIndexed { i, a -> Step("action", i, a.id, a.type, a.config) }
        checkStorable(flow, problems)
        checkStepIds(steps, problems)
        checkScreenTexts(meta, flow, problems)
        val setupTargets = checkSetup(meta, steps, ScreenTexts.uses(flow).mapNotNull { ScreenTexts.placeholderId(it.value) }.toSet(), problems)
        val screenApps = ScreenApps.used(flow)
        val entries = steps.associateWith { step -> catalogEntry(step) }

        steps.forEach { step ->
            val entry = entries.getValue(step) ?: return@forEach
            step.config.forEach { (key, value) ->
                val text = value.text()
                if ("{{" in text && entry.keys[key]?.isFixedChoice() == true) {
                    problems += step.finding(Reason.CHOICE_FROM_VARIABLE, key, "must be one of its fixed choices, not a variable")
                }
                val isSetup = Triple(step.kind, step.id, key) in setupTargets
                // The app the screen steps act in is part of the flow, and listed before it is installed.
                val screenApp = step.type == "OPEN_APP" && key == "package_name" && text in screenApps
                if (FieldPolicy.isPersonal(key) && !screenApp) {
                    when {
                        isSetup -> Unit
                        "{{" in text -> problems += step.finding(Reason.PERSONAL_FROM_VARIABLE, key, "personal data may not come from a variable")
                        text.isNotBlank() -> problems += step.finding(Reason.PERSONAL_DATA, key, "personal data must be empty or a setup field")
                    }
                }
                if (key in URL_KEYS && !isSetup) checkUrl(step, key, text, problems)
                // The taint and global rules read these names as written; a built name would be another one at run time.
                if (key in VARIABLE_TARGET_KEYS && "{{" in text) {
                    problems += step.finding(Reason.VARIABLE_NAME_BUILT, key, "name the variable, do not build the name from another one")
                }
            }
            checkRegex(step, problems)
        }

        checkTaint(flow, steps, problems)
        checkGlobals(flow, steps, problems)

        val requirements = catalog.requirementsFor(flow)
        return Report(
            findings = problems,
            minAppVersion = requirements.minAppVersion,
            flavors = requirements.flavors,
            risks = flow.actions.map { it.type }.filter { it in HIGH_RISK }.distinct().sorted(),
        )
    }

    private fun catalogEntry(step: Step): FlowCatalog.StepEntry? = when (step.kind) {
        "trigger" -> catalog.triggers[step.type]
        "condition" -> catalog.conditions[step.type]
        else -> if (ScreenGestures.matches(step.type, step.config)) screenEntry(step.type) else catalog.actions[step.type]
    }

    /** A tap or swipe at coordinates is not in the catalog, but its settings are checked like any step's. */
    private fun screenEntry(type: String) = FlowCatalog.StepEntry(
        since = "0",
        flavors = listOf("github"),
        keys = ScreenGestures.keys(type).associateWith { FlowCatalog.KeyEntry(since = "0", input = "TextInput") },
    )

    /**
     * What a schema 2 flow can hold beyond plain settings. Steps that find something on screen are
     * taken when what they look for can be read here: by its words or its id, in an app the flow
     * names. What is on screen may not be read into the flow (`UI_QUERY`), which could then send it
     * anywhere, and a step that reworks text into a variable would pass the rules below unread.
     */
    private fun checkStorable(flow: FlowJson, problems: MutableList<Finding>) {
        flow.actions.forEachIndexed { i, a ->
            val screen = isGuardedUiStep(a.type, a.config)
            if (V2Actions.contains(a.type) && !ScreenGestures.matches(a.type, a.config) && (!screen || a.type !in SCREEN_STEPS)) {
                problems += a.finding(i, Reason.STEP_NOT_TAKEN, "flow.json actions[$i].type: the store does not take ${a.type} steps")
            }
            val locators = ScreenTexts.locators(a)
            if (locators.any { it !is Locator.Node } || ScreenTexts.predicates(a).any { it is UiPredicate.RegionStable }) {
                val message = "may find things on screen only by their text or id, not by position or by reading a picture"
                problems += a.finding(i, Reason.FOUND_BY_POSITION, "flow.json actions[$i]: $message")
            }
            if (locators.any { it.window != WindowKind.APP && it.window != WindowKind.DIALOG }) {
                problems += a.finding(i, Reason.OTHER_WINDOW, "flow.json actions[$i]: may act only in an app's own windows")
            }
            if (a.origin != null) problems += "flow.json actions[$i].origin: must be removed"
        }
        if (flow.source != null) problems += "flow.json source: must be removed"
        val declared = flow.execution?.allowedPackages.orEmpty().toSet()
        val used = ScreenApps.used(flow)
        when {
            !ScreenApps.hasScreenSteps(flow) ->
                if (declared.isNotEmpty()) problems += "flow.json execution.allowed_packages: must be empty"
            // One app may be declared for steps that name none, such as Back.
            used.isEmpty() -> if (declared.size != 1) {
                problems += Finding("flow.json execution.allowed_packages: name the one app these steps act in", Reason.APP_NOT_NAMED)
            }
            // The other way round, an app used but not declared, is refused with the schema's rules.
            (declared - used).isNotEmpty() ->
                problems += "flow.json execution.allowed_packages: no step acts in ${(declared - used).sorted().joinToString()}"
        }
        (declared + used).filter(ScreenApps::isOffLimits).sorted().forEach {
            val text = "flow.json execution.allowed_packages: a store flow may not act in $it"
            problems += Finding(text, Reason.APP_OFF_LIMITS, detail = it)
        }
    }

    private fun com.nexflow.core.flowschema.ActionJson.finding(index: Int, reason: Reason, text: String) =
        Finding(text, reason, "action", index, type)

    /** The words of the screen steps are fixed, or filled in whole by the installer: never put together at run time. */
    private fun checkScreenTexts(meta: StoreMeta, flow: FlowJson, problems: MutableList<Finding>) {
        val asked = meta.setup.filter { it.target.kind == SetupField.Target.SCREEN_TEXT }.map { it.id }.toSet()
        ScreenTexts.uses(flow).filter { "{{" in it.value }.forEach { use ->
            val where = "flow.json action ${use.action} (${use.type}) ${use.pointer}"
            val id = ScreenTexts.placeholderId(use.value)
            when {
                id != null -> if (id !in asked) problems += "$where: no screen_text setup field has the id $id"
                use.role != ScreenTexts.Role.TYPED ->
                    problems += Finding("$where: must be written out, not built from a variable", Reason.TEXT_BUILT)
                SETUP_REFERENCE in use.value -> problems += "$where: a setup value must be the whole text"
            }
        }
        if (ScreenApps.hasScreenSteps(flow) && meta.testedOn == null) {
            problems += "meta.json tested_on: name the phone language the flow was tried in; its steps look for words on screen"
        }
        meta.testedOn?.let {
            if (!LANGUAGE_TAG.matches(it.language)) problems += "meta.json tested_on.language: \"${it.language}\" is not a language tag such as zh-TW"
            if (it.android != null && !ANDROID_VERSION.matches(it.android!!)) problems += "meta.json tested_on.android: use a version such as 16"
            if (it.brand != null && it.brand!!.length !in 1..30) problems += "meta.json tested_on.brand: 1 to 30 characters"
        }
    }

    private fun checkMeta(
        folder: String,
        meta: StoreMeta,
        flow: FlowJson,
        base: Pair<StoreMeta, FlowJson>?,
        problems: MutableList<Finding>,
    ) {
        if (!SLUG.matches(meta.slug)) problems += "meta.json slug: \"${meta.slug}\" must match ${SLUG.pattern}"
        if (meta.slug != folder) problems += "meta.json slug: \"${meta.slug}\" must equal its folder name \"$folder\""
        if (meta.slug in revokedSlugs) problems += "meta.json slug: \"${meta.slug}\" was revoked and can never be reused"
        if (meta.version < 1) problems += "meta.json version: must be 1 or more"
        if (base != null) {
            val (baseMeta, baseFlow) = base
            val changed = baseMeta.copy(version = meta.version) != meta || baseFlow != flow
            if (changed && meta.version <= baseMeta.version) {
                problems += "meta.json version: the flow changed, so version must go above ${baseMeta.version}"
            }
            // People update a flow already running on their phone: they need to know what they agree to.
            if (meta.version > baseMeta.version) {
                // Each language on its own: a reader of one would otherwise be told about the update before.
                val stale = meta.changelog.filter { (lang, text) -> text.isNotBlank() && text == baseMeta.changelog[lang] }.keys
                if (meta.changelog.values.all { it.isBlank() }) {
                    problems += "meta.json changelog: say what changed since version ${baseMeta.version}"
                } else if (stale.isNotEmpty()) {
                    problems += "meta.json changelog: still describes version ${baseMeta.version} in " +
                        "${stale.joinToString()}; say what changed since"
                }
            }
        }
        meta.changelog.forEach { (lang, text) ->
            if (lang !in meta.languages) problems += "meta.json changelog.$lang: use a language listed in languages"
            if (text.length > MAX_CHANGELOG) problems += "meta.json changelog.$lang: at most $MAX_CHANGELOG characters"
        }
        if (meta.languages.isEmpty()) problems += "meta.json languages: at least one language is required"
        meta.languages.forEach { (lang, text) ->
            if (lang !in StoreJson.LANGUAGES) problems += "meta.json languages.$lang: use one of ${StoreJson.LANGUAGES}"
            if (text.title.isBlank()) problems += "meta.json languages.$lang.title: must not be blank"
            if (text.title.length > 60) problems += "meta.json languages.$lang.title: at most 60 characters"
            if (text.description.length > 2000) problems += "meta.json languages.$lang.description: at most 2000 characters"
        }
        if (meta.tags.size > 10) problems += "meta.json tags: at most 10"
        meta.tags.filterNot { TAG.matches(it) }.forEach { problems += "meta.json tags: \"$it\" must match ${TAG.pattern}" }
        if (flow.enabled) problems += "flow.json enabled: must be false; the user turns a store flow on"
    }

    /**
     * A choice decides what a step does, so a reviewer has to be able to read it: one filled from
     * a variable could, for example, open a link that the flow seems not to use.
     */
    private fun FlowCatalog.KeyEntry.isFixedChoice() = values != null || valueType == FlowCatalog.ValueType.BOOLEAN

    /** A setup field names its step by id, so an id two steps share would excuse both from the rules. */
    private fun checkStepIds(steps: List<Step>, problems: MutableList<Finding>) {
        steps.groupBy { it.kind to it.id }.values.filter { it.size > 1 }.forEach { same ->
            problems += "flow.json: ${same.joinToString { it.where }} share the id ${same.first().id}"
        }
    }

    /** @return the (kind, step id, key) triples the setup fields take over. */
    private fun checkSetup(
        meta: StoreMeta,
        steps: List<Step>,
        placeholders: Set<String>,
        problems: MutableList<Finding>,
    ): Set<Triple<String, String, String>> {
        val targets = mutableSetOf<Triple<String, String, String>>()
        val ids = mutableSetOf<String>()
        meta.setup.forEachIndexed { i, field: SetupField ->
            val where = "meta.json setup[$i]"
            if (!SETUP_ID.matches(field.id)) problems += "$where.id: \"${field.id}\" must match ${SETUP_ID.pattern}"
            if (!ids.add(field.id)) problems += "$where.id: \"${field.id}\" is used twice"
            val t = field.target
            val step = steps.find { it.kind == t.kind && it.id == t.item }
            if (t.kind == SetupField.Target.SCREEN_TEXT) {
                if (t != SetupField.Target.screenText(field.id)) problems += "$where.target: item must be empty and key must be ${field.id}"
                if (field.id !in placeholders) problems += "$where.target: no screen step uses ${ScreenTexts.placeholder(field.id)}"
                // There is no value of the author's to fall back to.
                if (field.optional) problems += "$where.optional: a screen text is always needed"
            } else if (step == null) {
                problems += "$where.target: no ${t.kind} with id ${t.item}"
            } else {
                val value = step.config[t.key]?.text()
                if (catalogEntry(step)?.keys?.containsKey(t.key) != true) {
                    problems += "$where.target.key: \"${t.key}\" is not a setting of ${step.type}"
                }
                if (!value.isNullOrEmpty()) problems += "$where.target: ${step.where}.${t.key} must be left empty in flow.json"
            }
            if (!targets.add(Triple(t.kind, t.item, t.key))) problems += "$where.target: already taken by another setup field"
            meta.languages.keys.filter { field.label[it].isNullOrBlank() }
                .forEach { problems += "$where.label: missing for language $it" }
        }
        return targets
    }

    /**
     * A URL is either filled in by the user at install, or a fixed https address on a fixed public
     * host. Variables may vary the path and query but never the host: otherwise the flow decides
     * at run time where to send things, and `localhost` or a LAN address reaches services on the
     * phone or its network that were never meant to face the internet.
     *
     * The host must also be written the ordinary way. Parsers disagree about the unusual ones (a
     * user name, a backslash, `127.1`), so what is checked here might not be where the flow goes.
     */
    private fun checkUrl(step: Step, key: String, text: String, problems: MutableList<Finding>) {
        fun refuse(reason: Reason, message: String) {
            problems += step.finding(reason, key, message)
        }
        if (text.isBlank()) {
            // A notification's tap URL only matters when tapping opens a URL.
            if (key != "tap_url") refuse(Reason.URL_MISSING, "must be a fixed https URL or a setup field")
            return
        }
        if (!text.startsWith("https://")) {
            refuse(Reason.URL_NOT_HTTPS, "must start with https://")
            return
        }
        val authority = text.removePrefix("https://").takeWhile { it !in "/?#" }
        // Only A-Z: lowercase() would also turn a look-alike such as the Kelvin sign into a plain k.
        val host = authority.replace(PORT, "").map { if (it in 'A'..'Z') it.lowercaseChar() else it }.joinToString("")
        when {
            "{{" in authority || authority.isBlank() ->
                refuse(Reason.URL_HOST_BUILT, "the host must be written out, not built from a variable")
            '@' in authority -> refuse(Reason.URL_USER_INFO, "may not have a user name or password before the host")
            !isPublicHost(host) ->
                refuse(Reason.URL_NOT_PUBLIC, "\"$host\" is a local or private address, or not a plain host name")
        }
    }

    private fun checkRegex(step: Step, problems: MutableList<Finding>) {
        if (step.config["match_mode"]?.text() != TextMatcher.MODE_REGEX) return
        PATTERN_KEYS.forEach { key ->
            val pattern = step.config[key]?.text() ?: return@forEach
            when {
                pattern.length > TextMatcher.MAX_PATTERN_LENGTH -> problems += step.finding(
                    Reason.REGEX_TOO_LONG, key, "a regex may be at most ${TextMatcher.MAX_PATTERN_LENGTH} characters",
                    detail = TextMatcher.MAX_PATTERN_LENGTH.toString(),
                )
                runCatching { Regex(pattern) }.isFailure ->
                    problems += step.finding(Reason.REGEX_INVALID, key, "not a valid regex")
            }
        }
    }

    /**
     * Data from outside the phone may not reach a [FieldPolicy.SINKS] field, directly or through a
     * variable it was copied into. The sources are trigger values, an HTTP reply, whatever an
     * action other than Set variable stores into a variable (a clipboard, say), and the choice made
     * in a menu whose options hold any of these.
     */
    private fun checkTaint(flow: FlowJson, steps: List<Step>, problems: MutableList<Finding>) {
        val tainted = mutableSetOf(HTTP_STATUS)
        val actions = steps.filter { it.kind == "action" }
        actions.forEach { a ->
            if (a.type != "SET_VARIABLE") {
                listOf("response_var", "variable_name").mapNotNullTo(tainted) { a.config[it]?.text()?.trim()?.takeIf(String::isNotEmpty) }
            }
        }
        // What the user types at an Ask for input step is theirs, not the author's.
        actions.filter { it.type == "ASK_INPUT" }.forEach { a ->
            a.config["output_variable"]?.text()?.trim()?.takeIf(String::isNotEmpty)?.let { tainted += it }
        }
        // Set variable copies taint from its value to its target; repeat until nothing changes.
        do {
            val before = tainted.size
            actions.filter { it.type == "SHOW_MENU" }.forEach { a ->
                if (a.config["options"]?.let { isTainted(it.text(), tainted) } == true) tainted += MENU_CHOICE
            }
            actions.filter { it.type == "SET_VARIABLE" }.forEach { a ->
                val target = a.config["variable_name"]?.text()?.trim().orEmpty()
                val value = a.config.values.joinToString(" ") { it.text() }
                if (target.isNotEmpty() && isTainted(value, tainted)) tainted += target
            }
        } while (tainted.size != before)

        steps.forEach { step ->
            step.config.forEach { (key, value) ->
                // Typing goes wherever the cursor is taken: an address bar, a payee, a message to anyone.
                val typed = step.type == "UI_SET_TEXT" && key == "text"
                if ((typed || FieldPolicy.isSink(key)) && isTainted(value.text(), tainted)) {
                    val message = "may not use data from outside the phone (trigger values, HTTP replies, or variables copied from them)"
                    problems += step.finding(Reason.OUTSIDE_DATA, key, message)
                }
            }
        }
    }

    private fun isTainted(text: String, tainted: Set<String>): Boolean =
        ExpressionEvaluator.references(text).any { it.startsWith(FlowInterpreter.TRIGGER_PREFIX) || it in tainted }

    /** A store flow may use only the globals it declares; anything else is another flow's data. */
    private fun checkGlobals(flow: FlowJson, steps: List<Step>, problems: MutableList<Finding>) {
        val declared = flow.globalVariables.map { it.name }.toSet()
        val prefix = FlowInterpreter.GLOBAL_PREFIX
        steps.forEach { step ->
            step.config.forEach { (key, value) ->
                val text = value.text()
                val names = ExpressionEvaluator.references(text).filter { it.startsWith(prefix) }.toMutableSet()
                if (key in VARIABLE_TARGET_KEYS && text.trim().startsWith(prefix)) names += text.trim()
                names.map { it.removePrefix(prefix) }.filter { it !in declared }.forEach {
                    val message = "uses global $prefix$it, which this flow does not declare"
                    problems += step.finding(Reason.GLOBAL_UNDECLARED, key, message, detail = it)
                }
            }
        }
    }

    private fun kotlinx.serialization.json.JsonElement.text(): String =
        (this as? JsonPrimitive)?.contentOrNull ?: toString()

    companion object {
        val SLUG = Regex("^[a-z0-9-]{3,50}$")
        val TAG = Regex("^[a-z0-9-]{1,30}$")
        val SETUP_ID = Regex("^[a-z0-9_]{1,40}$")

        /** Steps that find things on screen and can be reviewed by reading them; see [checkStorable]. */
        private val SCREEN_STEPS = setOf(
            "UI_TAP", "UI_LONG_PRESS", "UI_SET_TEXT", "UI_SET_CHECKED", "UI_SCROLL_TO",
            "UI_WAIT", "UI_ASSERT", "UI_WAIT_FOR_USER", "UI_GLOBAL_ACTION",
        )
        private const val SETUP_REFERENCE = "{{setup."
        private val LANGUAGE_TAG = Regex("^[A-Za-z]{2,3}(-[A-Za-z0-9]{2,8}){0,3}$")
        private val ANDROID_VERSION = Regex("^[0-9]{1,2}(\\.[0-9]{1,2})?$")
        private const val MAX_CHANGELOG = 500
        private val URL_KEYS = setOf("url", "tap_url")
        private val LOCAL_DOMAINS = listOf(".localhost", ".localdomain", ".local", ".internal", ".lan", ".home.arpa")
        private val PATTERN_KEYS = listOf("keyword", "body_keyword")
        private val VARIABLE_TARGET_KEYS = setOf("variable_name", "response_var", "output_variable")
        private const val HTTP_STATUS = "__http_status__"
        /** What Show menu stores the picked option in. */
        private const val MENU_CHOICE = "__menu_choice__"

        /** Actions that cost money, send data off the phone, act for the user, or write files. */
        val HIGH_RISK = com.nexflow.core.flowschema.StoreRisk.HIGH_RISK

        private val PORT = Regex(":\\d{1,5}$")
        private const val HOST_LABEL = "[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?"

        /** Labels and a top-level domain, which starts with a letter: `127.1` and `0x7f.1` are addresses. */
        private val HOST_NAME = Regex("^($HOST_LABEL\\.)+[a-z]([a-z0-9-]{0,61}[a-z0-9])?$")

        /** Four plain decimal numbers. With a leading zero some parsers read a number as octal. */
        private val IPV4 = Regex("^(0|[1-9]\\d{0,2})(\\.(0|[1-9]\\d{0,2})){3}$")

        /**
         * A plain host name or IPv4 address that is not loopback, private, link-local or
         * carrier-grade NAT. IPv6 literals and names outside ASCII are refused; an international
         * name is written in its `xn--` form, which nobody mistakes for the name it imitates.
         */
        fun isPublicHost(host: String): Boolean {
            if (IPV4.matches(host)) {
                val octets = host.split('.').map { it.toInt() }
                val (a, b, c) = octets
                return octets.all { it <= 255 } &&
                    !(a == 10 || a == 127 || a == 0 || a >= 224 || (a == 169 && b == 254) || (a == 172 && b in 16..31) ||
                        (a == 192 && b == 168) || (a == 100 && b in 64..127) ||
                        // Protocol assignments and benchmarking: never a server on the internet.
                        (a == 192 && b == 0 && c == 0) || (a == 198 && b in 18..19))
            }
            return HOST_NAME.matches(host) && LOCAL_DOMAINS.none { host.endsWith(it) }
        }
    }
}
