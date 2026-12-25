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
package com.nexflow.data.store

import com.nexflow.core.automation.model.ConfiguredStep
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.flowschema.FieldPolicy
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.JsonPrimitive

/**
 * The [SecretMask] of any flow, whether it came from the store or the user wrote it themselves.
 *
 * A store flow's secrets are the setup answers its installer marked secret ([StoreSecrets]). A
 * flow without an install record has no such list, so what counts as secret is worked out from
 * the flow: header values, the credentials in a URL, and variables named like one (see the
 * AI_SECRET_MASKING plan). Only values that are certainly credentials are taken; a phone number
 * or an SSID is private but not a credential, and hiding it would stop the AI from editing it.
 *
 * A value containing `{{variable}}` is not a secret itself, the variable it names is.
 *
 * [maskFor] with `includePersonal` also takes phone numbers and contacts (the AI chat's "hide
 * phone numbers" setting). The execution log does not: a number there is what the user wants to see.
 */
@Singleton
class FlowSecrets @Inject constructor(private val store: StoreSecrets) {

    suspend fun maskFor(flow: Flow, includePersonal: Boolean = false): SecretMask =
        store.maskFor(flow.id) + derive(flow, includePersonal)

    companion object {
        /** A variable called this holds a credential. */
        fun isSecretName(name: String): Boolean = VARIABLE_NAME.containsMatchIn(name)

        /** The text of [step] where a credential goes, as written, so a `{{variable}}` there can be followed. */
        fun credentialTexts(step: ConfiguredStep): List<String> =
            step.configJson.flatMap { (key, element) ->
                val text = (element as? JsonPrimitive)?.takeIf { it.isString }?.content
                when {
                    text == null -> emptyList()
                    key in FieldPolicy.SECRET -> listOf(text)
                    key in URL_KEYS -> urlSecrets(text)
                    else -> emptyList()
                }
            }

        /** Mask of the credentials found in [flow] itself. */
        fun derive(flow: Flow, includePersonal: Boolean = false): SecretMask {
            val found = linkedSetOf<String>()
            val steps: List<ConfiguredStep> = flow.triggers + flow.conditions + flow.actions
            for (step in steps) {
                for ((key, element) in step.configJson) {
                    val text = (element as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                    when {
                        key in FieldPolicy.SECRET -> found += headerValues(text)
                        key in URL_KEYS -> found += urlSecrets(text)
                        includePersonal && key in PERSONAL_KEYS -> found += text
                    }
                }
            }
            for (variable in flow.variables) {
                if (VARIABLE_NAME.containsMatchIn(variable.name)) found += variable.defaultValue
            }
            // The id comes from the value, so a placeholder kept in a stored conversation still
            // names the same secret after the flow has been edited and the mask rebuilt.
            return SecretMask(found.map { it.trim() }.filter { it.isLiteral() }.associateBy(::idOf))
        }

        /** `Name: value` per line; the value is what is secret. */
        private fun headerValues(text: String): List<String> =
            text.lineSequence().mapNotNull { line -> line.substringAfter(':', "").takeIf { ':' in line } }.toList()

        private fun urlSecrets(url: String): List<String> {
            val out = mutableListOf<String>()
            USERINFO.find(url)?.groupValues?.get(1)?.let { out += it.split(USERINFO_SEPARATOR) }
            QUERY_PARAM.findAll(url).forEach { m ->
                if (PARAM_NAME.matches(m.groupValues[1])) out += m.groupValues[2]
            }
            return out
        }

        private fun String.isLiteral() = isNotEmpty() && "{{" !in this

        private fun idOf(value: String): String =
            MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).take(4)
                .joinToString("") { "%02x".format(it) }.let { "auto_$it" }

        private val URL_KEYS = setOf("url", "tap_url")

        /** Not coordinates: a number such as 25.04 would also be found inside other numbers. */
        private val PERSONAL_KEYS = setOf("number", "contact")
        private val USERINFO = Regex("""^[A-Za-z][A-Za-z0-9+.\-]*://([^/?#@]*)@""")

        /** The `:` between a user and a password, not the one inside `{{g:name}}`. */
        private val USERINFO_SEPARATOR = Regex(""":(?![^{}]*\}\})""")
        private val QUERY_PARAM = Regex("""[?&]([^=&#]+)=([^&#]*)""")
        private val PARAM_NAME = Regex(
            "(?i)(api[_-]?key|key|token|access[_-]?token|secret|password|pass|auth|sig|signature)",
        )
        private val VARIABLE_NAME = Regex(
            "(?i)(api[_-]?key|token|secret|password|passwd|auth|signature)",
        )
    }
}
