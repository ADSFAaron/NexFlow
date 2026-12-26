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

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * The flow store's files (docs/flow-store/DESIGN.md, "商店的檔案格式"). Shared by the store CLI,
 * which writes and checks them, and the app, which reads them.
 */

/** `flows/<slug>/meta.json`: what a person writes next to a flow. */
@Serializable
data class StoreMeta(
    val slug: String,
    val version: Int,
    val languages: Map<String, Text>,
    val tags: List<String> = emptyList(),
    val setup: List<SetupField> = emptyList(),
    /**
     * Language code to what changed in this version, shown to someone deciding whether to update.
     * Only since the version before, not a history. Plain text. Empty for a flow's first version.
     */
    val changelog: Map<String, String> = emptyMap(),
    /** The phone the author ran it on. Required of a flow with screen steps, which look for words on it. */
    @SerialName("tested_on") val testedOn: TestedOn? = null,
) {
    @Serializable
    data class Text(val title: String, val description: String = "")

    @Serializable
    data class TestedOn(
        /** The phone's language as a BCP 47 tag: the one the words on screen were in. */
        val language: String,
        /** Android version as people know it, e.g. "16". */
        val android: String? = null,
        val brand: String? = null,
    )
}

/**
 * One value the user fills in at install; it replaces the whole of one config field, or, for
 * [Target.SCREEN_TEXT], every `{{setup.<id>}}` in the flow's screen steps.
 */
@Serializable
data class SetupField(
    val id: String,
    val target: Target,
    /** Language code to label. */
    val label: Map<String, String>,
    val secret: Boolean = false,
    /**
     * The flow works without a value here, so install does not insist on one. Left blank, the
     * field keeps what the author wrote in flow.json (usually empty, e.g. "any Wi-Fi"). A field that
     * has no sensible default (a token, a chat address) stays required, which is the default.
     */
    val optional: Boolean = false,
) {
    /** A step cannot look for an empty text, so a [Target.SCREEN_TEXT] is needed whatever [optional] says. */
    val required: Boolean get() = !optional || target.kind == Target.SCREEN_TEXT

    @Serializable
    data class Target(
        /** `trigger`, `condition`, `action` or [SCREEN_TEXT]. */
        val kind: String,
        /** The step's id in flow.json; empty for [SCREEN_TEXT]. */
        val item: String,
        /** The config key; the setup field's own id for [SCREEN_TEXT]. */
        val key: String,
    ) {
        companion object {
            /** One text the same person sees in several places: a target, its fallbacks, a wait. */
            const val SCREEN_TEXT = "screen_text"

            /**
             * Never in a store file: what [SCREEN_TEXT] becomes in an install record, one for each
             * place it was written to. [key] is then a JSON pointer (see [ScreenTexts.Use]).
             */
            const val ACTION_PATH = "action_path"

            fun screenText(setupId: String) = Target(SCREEN_TEXT, "", setupId)
        }
    }
}

/** What the store treats as risky, shared by the CLI that publishes flows and the app that updates them. */
object StoreRisk {
    /** Actions that cost money, send data off the phone, act for the user, or write files. */
    val HIGH_RISK = setOf(
        "SEND_SMS", "CALL_PHONE", "HTTP_REQUEST", "LAUNCH_SHORTCUT",
        "UI_TAP", "UI_LONG_PRESS", "UI_SET_TEXT", "UI_SET_CHECKED", "UI_GESTURE", "WRITE_FILE", "SET_WALLPAPER",
        // The address a browser is opened with can carry anything the flow holds.
        "OPEN_URL",
    )
}

/** `revoked.json`. A revoked slug can never be used again. */
@Serializable
data class StoreRevoked(val revoked: List<Entry> = emptyList()) {
    @Serializable
    data class Entry(
        val slug: String,
        /** `malicious` (the app disables the flow) or `broken` (it only tells the user). */
        val reason: String,
        val date: String,
        val note: String = "",
    )
}

/** `featured.json`: slugs the store lists first, in this order. Maintainers edit it. */
@Serializable
data class StoreFeatured(val featured: List<String> = emptyList())

/** `maintainers.json`: GitHub logins whose flows the store marks official. */
@Serializable
data class StoreMaintainers(val maintainers: List<String> = emptyList())

/** `index.json`: what the app downloads first, signed at publish. */
@Serializable
data class StoreIndex(
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    @EncodeDefault
    @SerialName("index_version")
    val indexVersion: Int = CURRENT_VERSION,
    @SerialName("generated_at") val generatedAt: String,
    val flows: List<Entry>,
    val revoked: List<StoreRevoked.Entry> = emptyList(),
    /** From featured.json, minus anything not in [flows]. */
    val featured: List<String> = emptyList(),
) {
    @Serializable
    data class Entry(
        val slug: String,
        val version: Int,
        val author: String,
        /** The author is in maintainers.json. */
        val official: Boolean = false,
        val languages: Map<String, StoreMeta.Text>,
        val tags: List<String>,
        @SerialName("min_app_version") val minAppVersion: String,
        val flavors: List<String>,
        val risks: List<String>,
        @SerialName("setup_count") val setupCount: Int,
        /** Path of the [StoreBundle] file, relative to the index. */
        val bundle: String,
        val sha256: String,
    )

    companion object {
        /** 2: the bundles carry schema v2 flows. An app refuses any other version. */
        const val CURRENT_VERSION = 2
    }
}

/** One download per flow: its meta and flow together, so one sha256 covers both. */
@Serializable
data class StoreBundle(val meta: StoreMeta, val flow: FlowJson)

/** The flow store's JSON dialect: stable, readable output, and tolerant input. */
object StoreJson {
    @OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
    val json = Json {
        prettyPrint = true
        prettyPrintIndent = "  "
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    /** Store languages, in the order the app falls back through them. */
    val LANGUAGES = listOf("en", "zh-TW", "zh-CN", "ja")
}
