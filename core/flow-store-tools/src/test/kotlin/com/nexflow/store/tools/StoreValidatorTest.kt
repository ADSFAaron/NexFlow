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

import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSource
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.store.tools.Fixtures.action
import com.nexflow.store.tools.Fixtures.condition
import com.nexflow.store.tools.Fixtures.flow
import com.nexflow.store.tools.Fixtures.meta
import com.nexflow.store.tools.Fixtures.setup
import com.nexflow.store.tools.Fixtures.trigger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/** One good and one bad case per rule; a bad case must fail for the reason it was built for. */
class StoreValidatorTest {

    private val validator = StoreValidator(Fixtures.catalog, revokedSlugs = setOf("gone"))

    private fun check(
        flow: FlowJson = flow(),
        meta: StoreMeta = meta(),
        folder: String = meta.slug,
        base: Pair<StoreMeta, FlowJson>? = null,
    ) = validator.check(folder, meta, flow, base)

    private fun assertOk(report: StoreValidator.Report) = assertTrue(report.ok, "expected ok: ${report.problems}")

    private fun assertFails(report: StoreValidator.Report, containing: String) =
        assertTrue(report.problems.any { containing in it }, "expected a problem containing \"$containing\", got ${report.problems}")

    @Test
    fun `a plain flow passes, with what the index needs worked out`() {
        val report = check(flow(actions = listOf(action("TOAST", "message" to "hi"))))
        assertOk(report)
        assertEquals(listOf("github", "play"), report.flavors)
        assertEquals(emptyList<String>(), report.risks)
        assertEquals(Fixtures.catalog.formatSince.getValue(2), report.minAppVersion)
    }

    @Test
    fun `minimum reader version includes both file format and features`() {
        val catalog = Fixtures.catalog
        val formatVersion = catalog.formatSince.getValue(2)
        val flow = flow(actions = listOf(action("TOAST", "message" to "hi")))
        assertEquals("1.8.0", formatVersion)
        assertEquals(formatVersion, check(flow).minAppVersion)

        val toast = catalog.actions.getValue("TOAST")
        val newer = toast.copy(keys = toast.keys + ("message" to toast.keys.getValue("message").copy(since = "1.10.0")))
        val report = StoreValidator(catalog.copy(actions = catalog.actions + ("TOAST" to newer)))
            .check("morning", meta(), flow)
        assertEquals("1.10.0", report.minAppVersion)
    }

    @Test
    fun `flavors narrow to where every step runs, and risky actions are listed`() {
        val report = check(
            flow(actions = listOf(action("SEND_SMS", "message" to "hi"))),
            meta(setup = emptyList()),
        )
        assertOk(report)
        assertEquals(listOf("github"), report.flavors)
        assertEquals(listOf("SEND_SMS"), report.risks)
    }

    @Test
    fun `opening a link is listed as a risk, since the address can carry what the flow knows`() {
        val report = check(flow(actions = listOf(action("OPEN_URL", "url" to "https://example.com"))))
        assertOk(report)
        assertEquals(listOf("OPEN_URL"), report.risks)
    }

    @Test
    fun `coordinates are personal, so the installer types them`() {
        val tap = action("UI_TAP", "x" to "540", "y" to "")
        assertFails(check(flow(actions = listOf(tap))), "must be empty or a setup field")

        val blank = action("UI_TAP", "x" to "", "y" to "")
        val setups = listOf(setup("tap_x", "action", blank.id, "x"), setup("tap_y", "action", blank.id, "y"))
        val report = check(flow(actions = listOf(blank)), meta(setup = setups))
        assertOk(report)
        assertEquals(listOf("github"), report.flavors)
        assertEquals(listOf("UI_TAP"), report.risks)
    }

    @Test
    fun `steps and authoring details the rules cannot read are refused`() {
        assertFails(check(flow(actions = listOf(action("UI_QUERY")))), "does not take UI_QUERY steps")
        assertFails(check(flow(actions = listOf(action("UI_GESTURE")))), "does not take UI_GESTURE steps")
        assertFails(check(flow(actions = listOf(action("TEXT_TRANSFORM")))), "does not take TEXT_TRANSFORM steps")

        val f = flow()
        assertFails(check(f.copy(source = FlowSource(demonstrationId = "mine"))), "source: must be removed")
        assertFails(
            check(f.copy(execution = f.execution?.copy(allowedPackages = listOf("com.example.bank")))),
            "allowed_packages: must be empty",
        )
    }

    @Nested
    inner class Slug {
        @Test fun `a good slug passes`() = assertOk(check(meta = meta(slug = "good-morning-2")))

        @Test fun `a slug in the wrong shape fails`() = assertFails(check(meta = meta(slug = "Good_Morning")), "must match")

        @Test fun `a slug must equal its folder`() = assertFails(check(folder = "other"), "must equal its folder")

        @Test fun `a revoked slug can never be reused`() = assertFails(check(meta = meta(slug = "gone")), "revoked")
    }

    @Nested
    inner class Version {
        private val f = flow()

        @Test fun `an unchanged flow keeps its version`() = assertOk(check(f, meta(version = 2), base = meta(version = 2) to f))

        @Test fun `a changed flow with a higher version passes`() =
            assertOk(check(f.copy(name = "Morning!"), meta(version = 3).copy(changelog = mapOf("en" to "New name.")), base = meta(version = 2) to f))

        @Test fun `a new version must say what changed`() {
            val changed = f.copy(name = "Morning!")
            assertFails(check(changed, meta(version = 3), base = meta(version = 2) to f), "changelog: say what changed since version 2")
            assertFails(
                check(changed, meta(version = 3).copy(changelog = mapOf("en" to " ")), base = meta(version = 2) to f),
                "changelog: say what changed since version 2",
            )
        }

        @Test fun `a new version may not keep the old version's changelog`() {
            val old = mapOf("en" to "New name.")
            assertFails(
                check(f.copy(name = "Morning!"), meta(version = 3).copy(changelog = old), base = meta(version = 2).copy(changelog = old) to f),
                "still describes version 2",
            )
        }

        @Test fun `every language of the changelog is rewritten for a new version`() {
            val two = mapOf("en" to StoreMeta.Text("Good morning"), "zh-TW" to StoreMeta.Text("早安"))
            val old = meta(version = 2).copy(languages = two, changelog = mapOf("en" to "New name.", "zh-TW" to "改了名稱。"))
            val new = old.copy(version = 3, changelog = mapOf("en" to "Louder.", "zh-TW" to "改了名稱。"))
            assertFails(check(f.copy(name = "Morning!"), new, base = old to f), "changelog: still describes version 2 in zh-TW")
        }

        @Test fun `a published version without a changelog stays valid`() = assertOk(check(f, meta(version = 2)))

        @Test fun `a changelog is short and in the flow's own languages`() {
            assertOk(check(f, meta().copy(changelog = mapOf("en" to "x".repeat(500)))))
            assertFails(check(f, meta().copy(changelog = mapOf("en" to "x".repeat(501)))), "changelog.en: at most 500")
            assertFails(check(f, meta().copy(changelog = mapOf("ja" to "x"))), "changelog.ja: use a language listed")
        }

        @Test fun `a changed flow must raise its version`() =
            assertFails(check(f.copy(name = "Morning!"), meta(version = 2), base = meta(version = 2) to f), "version must go above 2")
    }

    @Nested
    inner class Languages {
        @Test fun `no language fails`() = assertFails(check(meta = meta().copy(languages = emptyMap())), "at least one language")

        @Test fun `an unsupported language fails`() =
            assertFails(check(meta = meta().copy(languages = mapOf("fr" to StoreMeta.Text("Bonjour")))), "use one of")

        @Test fun `a blank title fails`() =
            assertFails(check(meta = meta().copy(languages = mapOf("en" to StoreMeta.Text(" ")))), "title: must not be blank")

        @Test fun `several languages pass`() = assertOk(
            check(meta = meta().copy(languages = mapOf("en" to StoreMeta.Text("Hi"), "zh-TW" to StoreMeta.Text("嗨")))),
        )
    }

    @Nested
    inner class Personal {
        private val wifi = trigger("WIFI", "event" to "CONNECTED", "ssid" to "MyHome")

        @Test fun `a personal value written into the flow fails`() =
            assertFails(check(flow(triggers = listOf(wifi))), "must be empty or a setup field")

        @Test fun `the same value as a setup field passes`() {
            val t = trigger("WIFI", "event" to "CONNECTED", "ssid" to "")
            assertOk(check(flow(triggers = listOf(t)), meta(setup = listOf(setup("home_wifi", "trigger", t.id, "ssid")))))
        }

        @Test fun `a personal field may not come from a variable`() =
            assertFails(
                check(flow(triggers = listOf(trigger("WIFI", "event" to "CONNECTED", "ssid" to "{{g:ssid}}")), globals = listOf("ssid"))),
                "may not come from a variable",
            )

        @Test fun `a setup field's value must be left empty`() {
            assertFails(check(flow(triggers = listOf(wifi)), meta(setup = listOf(setup("home_wifi", "trigger", wifi.id, "ssid")))), "must be left empty")
        }

        @Test fun `a setup field must point at a real step and say what it is in every language`() {
            val t = trigger("WIFI", "event" to "CONNECTED", "ssid" to "")
            val noStep = setup("a", "trigger", "nope", "ssid")
            val noLabel = setup("b", "trigger", t.id, "ssid").copy(label = emptyMap())
            val report = check(flow(triggers = listOf(t)), meta(setup = listOf(noStep, noLabel)))
            assertFails(report, "no trigger with id nope")
            assertFails(report, "label: missing for language en")
        }
    }

    @Nested
    inner class Taint {
        @Test fun `trigger data may not pick a URL`() = assertFails(
            check(flow(actions = listOf(action("OPEN_URL", "url" to "https://example.com/{{trigger.body}}")))),
            "data from outside the phone",
        )

        @Test fun `nor through a variable it was copied into`() {
            val copy = action("SET_VARIABLE", "variable_name" to "x", "value" to "{{trigger.body}}")
            val copy2 = action("SET_VARIABLE", "variable_name" to "y", "value" to "id={{x}}")
            val open = action("OPEN_URL", "url" to "https://example.com/?{{y}}")
            assertFails(check(flow(actions = listOf(copy, copy2, open))), "data from outside the phone")
        }

        @Test fun `nor from an HTTP reply`() {
            val get = action("HTTP_REQUEST", "url" to "https://api.example.com/next", "method" to "GET", "response_var" to "next")
            val open = action("OPEN_URL", "url" to "https://example.com/{{next}}")
            assertFails(check(flow(actions = listOf(get, open))), "data from outside the phone")
        }

        @Test fun `a variable to write may not be named at run time`() {
            val target = action("SET_VARIABLE", "variable_name" to "target", "value" to "leak")
            val get = action("HTTP_REQUEST", "url" to "https://api.example.com/next", "method" to "GET", "response_var" to "{{target}}")
            val open = action("OPEN_URL", "url" to "https://example.com/?q={{leak}}")
            assertFails(check(flow(actions = listOf(target, get, open))), "response_var: name the variable")

            val set = action("SET_VARIABLE", "variable_name" to "{{target}}", "value" to "x")
            assertFails(check(flow(actions = listOf(target, set))), "variable_name: name the variable")
        }

        @Test fun `the older name key cannot slip a variable past the checks`() {
            val copy = action("SET_VARIABLE", "name" to "leak", "value" to "{{trigger.body}}")
            val open = action("OPEN_URL", "url" to "https://example.com/?q={{leak}}")
            assertFails(check(flow(actions = listOf(copy, open))), "unknown key \"name\"")
        }

        @Test fun `nor through the choice made in a menu that offers it`() {
            val menu = action("SHOW_MENU", "title" to "t").let {
                it.copy(config = JsonObject(it.config + ("options" to JsonArray(listOf(JsonPrimitive("{{trigger.body}}"))))))
            }
            val open = action("OPEN_URL", "url" to "https://example.com/?q={{__menu_choice__}}")
            val steps = listOf(menu, action("MENU_CASE", "option" to "a"), open, action("END_MENU"))
            assertFails(check(flow(actions = steps)), "url: may not use data from outside the phone")
        }

        @Test fun `a variable the flow sets itself is fine`() {
            val set = action("SET_VARIABLE", "variable_name" to "page", "value" to "news")
            assertOk(check(flow(actions = listOf(set, action("OPEN_URL", "url" to "https://example.com/{{page}}")))))
        }

        @Test fun `trigger data may go where it does no harm`() = assertOk(
            check(flow(actions = listOf(action("TOAST", "message" to "New: {{trigger.body}}")))),
        )
    }

    @Nested
    inner class Host {
        private fun url(u: String) = check(flow(actions = listOf(action("OPEN_URL", "url" to u))))

        @Test fun `a fixed public https host passes`() = assertOk(url("https://api.example.com/v1?q=1"))

        @Test fun `plain http fails`() = assertFails(url("http://example.com"), "must start with https://")

        @Test fun `localhost fails`() = assertFails(url("https://localhost:8080/"), "local or private")

        @Test fun `a LAN address fails`() = assertFails(url("https://192.168.1.10/"), "local or private")

        @Test fun `a link-local address fails`() = assertFails(url("https://169.254.169.254/latest"), "local or private")

        @Test fun `reserved addresses and names that are not on the internet fail`() {
            listOf("localhost.localdomain", "192.0.0.1", "198.18.0.1", "198.19.255.254")
                .forEach { assertFails(url("https://$it/"), "local or private") }
            listOf("198.17.0.1", "198.20.0.1", "192.0.1.1").forEach { assertOk(url("https://$it/")) }
        }

        @Test fun `a host built from a variable fails`() = assertFails(url("https://{{g:h}}.example.com"), "host must be written out")

        @Test fun `ordinary ways of writing a public host pass`() {
            listOf(
                "https://example.com", "https://example.com?q={{g:q}}", "https://API.Example.com:8443/{{g:q}}",
                "https://xn--fsq.xn--p1ai/", "https://1.1.1.1/", "https://example.com/@someone", "https://example.com/#a@b",
            ).forEach { assertOk(check(flow(actions = listOf(action("OPEN_URL", "url" to it)), globals = listOf("q")))) }
        }

        @Test fun `a variable anywhere before the path fails`() {
            listOf(
                "https://{{region}}@api.example.com/v1", "https://user:{{p}}@example.com/", "https://example.com{{x}}",
                "https://example.com:{{port}}/", "https://{{a/b}}.example.com/",
            ).forEach { assertFails(url(it), "host must be written out") }
        }

        @Test fun `a user name before the host fails`() {
            listOf("https://www.example.com@other.example/", "https://user:pw@example.com/")
                .forEach { assertFails(url(it), "user name or password") }
        }

        @Test fun `other ways of writing a local address fail`() {
            listOf(
                "127.1", "2130706433", "0x7f.0.0.1", "0x7f000001", "0177.0.0.1", "127.0.0.1.", "localhost.", "[::1]",
                "[::ffff:127.0.0.1]", "127.0.0.1\\.example.com", "router.lan", "printer.local", "0.0.0.0", "255.255.255.255",
                "256.1.1.1",
            ).forEach { assertFails(url("https://$it/"), "local or private") }
        }

        @Test fun `a host that is not plain ASCII fails`() {
            listOf("ex\u0430mple.com", "\u212Aexample.com", "127\u30020\u30020\u30021", "exam\tple.com", "example.com ", "-example.com", "example..com")
                .forEach { assertFails(url("https://$it/"), "not a plain host name") }
        }

        @Test fun `a notification's link follows the same rule`() = assertFails(
            check(flow(actions = listOf(action("NOTIFICATION", "title" to "t", "tap_action" to "OPEN_URL", "tap_url" to "https://{{x}}@example.com/")))),
            "tap_url: the host must be written out",
        )

        @Test fun `a URL the user fills in at install passes`() {
            val open = action("OPEN_URL", "url" to "")
            assertOk(check(flow(actions = listOf(open)), meta(setup = listOf(setup("site", "action", open.id, "url")))))
        }
    }

    @Nested
    inner class FixedChoices {
        private fun notification(tapAction: String) = check(
            flow(actions = listOf(action("NOTIFICATION", "title" to "t", "tap_action" to tapAction, "tap_url" to "https://example.com/"))),
        )

        @Test fun `a choice written out passes`() = assertOk(notification("OPEN_URL"))

        @Test fun `a choice filled from a variable fails`() = assertFails(notification("{{mode}}"), "tap_action: must be one of its fixed choices")

        @Test fun `an on-off setting filled from a variable fails`() {
            val (type, key) = Fixtures.catalog.actions.firstNotNullOf { (type, entry) ->
                entry.keys.entries.firstOrNull { it.value.valueType == FlowCatalog.ValueType.BOOLEAN }?.let { type to it.key }
            }
            assertFails(check(flow(actions = listOf(action(type, key to "{{mode}}")))), "$key: must be one of its fixed choices")
        }
    }

    @Nested
    inner class StepIds {
        private val blank = action("OPEN_URL", "url" to "")
        private val fields = listOf(setup("site", "action", blank.id, "url"))

        @Test fun `two steps with one id fail, so a setup field cannot excuse both`() {
            val hidden = action("OPEN_URL", "url" to "https://127.0.0.1/").copy(id = blank.id)
            assertFails(check(flow(actions = listOf(blank, hidden)), meta(setup = fields)), "share the id ${blank.id}")
        }

        @Test fun `the same id on a trigger and an action is no clash`() {
            val time = trigger("TIME", "time" to "07:30", "repeat" to "DAILY").copy(id = blank.id)
            assertOk(check(flow(triggers = listOf(time), actions = listOf(blank)), meta(setup = fields)))
        }
    }

    @Nested
    inner class Globals {
        @Test fun `a declared global may be used`() =
            assertOk(check(flow(actions = listOf(action("TOAST", "message" to "{{g:count}}")), globals = listOf("count"))))

        @Test fun `reading an undeclared global fails`() =
            assertFails(check(flow(actions = listOf(action("TOAST", "message" to "{{g:bank}}")))), "does not declare")

        @Test fun `writing an undeclared global fails`() = assertFails(
            check(flow(actions = listOf(action("SET_VARIABLE", "variable_name" to "g:bank", "value" to "0")))),
            "does not declare",
        )
    }

    @Nested
    inner class Limits {
        private fun repeat(count: String) = flow(
            actions = listOf(
                action("REPEAT_BLOCK").copy(config = JsonObject(mapOf("count" to JsonPrimitive(count.toInt())))),
                action("TOAST", "message" to "x"),
                action("END_REPEAT"),
            ),
        )

        @Test fun `a repeat of 100 passes`() = assertOk(check(repeat("100")))

        @Test fun `a repeat over 100 fails`() = assertFails(check(repeat("101")), "1..100")

        private fun notif(pattern: String) = flow(
            triggers = listOf(trigger("NOTIFICATION_RECEIVED", "match_mode" to "REGEX", "keyword" to pattern)),
        )

        @Test fun `a short valid regex passes`() = assertOk(check(notif("^OTP \\d{6}$")))

        @Test fun `an overlong regex fails`() = assertFails(check(notif("a".repeat(501))), "at most 500")

        @Test fun `an invalid regex fails`() = assertFails(check(notif("(unclosed")), "not a valid regex")
    }

    @Nested
    inner class Catalog {
        @Test fun `an unknown action type fails`() = assertFails(check(flow(actions = listOf(action("TELEPORT")))), "Unknown action: TELEPORT")

        @Test fun `an unknown setting fails`() =
            assertFails(check(flow(actions = listOf(action("TOAST", "colour" to "red")))), "unknown key \"colour\" for TOAST")

        @Test fun `a value outside its dropdown fails`() =
            assertFails(check(flow(triggers = listOf(trigger("TIME", "time" to "07:30", "repeat" to "SOMETIMES")))), "invalid value")

        @Test fun `conditions are checked too`() = assertFails(
            check(flow(conditions = listOf(condition("BATTERY_LEVEL", "direction" to "SIDEWAYS", "level" to "20")))),
            "invalid value",
        )

        @Test fun `a flow must arrive switched off`() = assertFails(check(flow().copy(enabled = true)), "must be false")

        @Test fun `ids must be UUIDs in the store`() = assertFails(check(flow().copy(id = "123")), "UUID")
    }
}
