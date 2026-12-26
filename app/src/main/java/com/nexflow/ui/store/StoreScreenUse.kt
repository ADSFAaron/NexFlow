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
package com.nexflow.ui.store

import android.app.LocaleManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.ScreenApps
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.onOneLine
import com.nexflow.data.store.StoreListing
import java.util.Locale

/**
 * What someone should know before installing a flow that works other apps by looking at the screen
 * (docs/flow-store/DESIGN.md, P7). None of it stops the install: the store's check refuses what may
 * never be done, and this says the rest.
 */
internal data class ScreenUse(
    /** The apps it acts in, by the name they have on this phone. */
    val apps: List<String>,
    /** The ones this phone does not have, or does not show to NexFlow, by package name. */
    val notFound: List<String>,
    val settings: Boolean,
    val startsByItself: Boolean,
    /** Language, Android version and brand of the author's phone. */
    val testedOn: String?,
    /** This phone's language and the author's, when the words on screen will not be the same. */
    val otherLanguage: Pair<String, String>?,
)

/** Null for a flow that does not look at the screen. [phone] is the language other apps show; this phone's when null. */
internal fun screenUse(
    context: Context,
    flow: FlowJson,
    meta: StoreMeta?,
    locale: Locale,
    phone: Locale? = null,
): ScreenUse? {
    if (!ScreenApps.hasScreenSteps(flow)) return null
    val shown = phone ?: phoneLocale(context)
    val packages = (ScreenApps.used(flow) + flow.execution?.allowedPackages.orEmpty()).sorted()
    val names = packages.associateWith { appName(context, it) }
    val tested = meta?.testedOn
    val written = tested?.let { Locale.forLanguageTag(it.language) }
    return ScreenUse(
        apps = names.values.filterNotNull().distinct(),
        notFound = names.filterValues { it == null }.keys.map { it.onOneLine() },
        settings = packages.any(ScreenApps::isSettings),
        startsByItself = ScreenApps.startsByItself(flow),
        testedOn = tested?.let { testedOnText(it, locale) },
        otherLanguage = written?.takeIf { StoreListing.storeLanguage(it) != StoreListing.storeLanguage(shown) }
            ?.let { shown.getDisplayName(locale) to it.getDisplayName(locale) },
    )
}

/** "Chinese (Taiwan) · Android 16 · samsung", in the language of [locale]. */
internal fun testedOnText(tested: StoreMeta.TestedOn, locale: Locale): String = listOfNotNull(
    Locale.forLanguageTag(tested.language).getDisplayName(locale),
    tested.android?.let { "Android $it" },
    tested.brand,
).joinToString(" · ").onOneLine()

@Composable
internal fun currentLocale(): Locale = LocalConfiguration.current.locales[0]

private fun appName(context: Context, packageName: String): String? = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
}.getOrNull()

/** The language of the phone, not the one chosen for NexFlow: other apps are in the former. */
internal fun phoneLocale(context: Context): Locale {
    val locales = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.getSystemService(LocaleManager::class.java)?.systemLocales
    } else {
        null
    }?.takeIf { !it.isEmpty } ?: Resources.getSystem().configuration.locales
    return locales[0]
}

@Composable
internal fun ScreenUseSection(use: ScreenUse) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.store_screen_title), style = MaterialTheme.typography.titleMedium)
        val separator = stringResource(R.string.store_screen_separator)
        if (use.apps.isNotEmpty()) Line(stringResource(R.string.store_screen_apps, use.apps.joinToString(separator)))
        if (use.settings) Line(stringResource(R.string.store_screen_settings), warning = true)
        if (use.startsByItself) Line(stringResource(R.string.store_screen_by_itself), warning = true)
        if (use.notFound.isNotEmpty()) {
            Line(stringResource(R.string.store_screen_not_found, use.notFound.joinToString(separator)), warning = true)
        }
        use.testedOn?.let { Line(stringResource(R.string.store_screen_tested_on, it)) }
        use.otherLanguage?.let { (phone, written) ->
            Line(stringResource(R.string.store_screen_other_language, phone, written), warning = true)
        }
    }
}

@Composable
private fun Line(text: String, warning: Boolean = false) = Text(
    "• $text",
    style = MaterialTheme.typography.bodyMedium,
    color = if (warning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
)
