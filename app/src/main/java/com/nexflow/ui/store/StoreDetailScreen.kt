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

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ConditionType
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.SetupField
import com.nexflow.data.onOneLine
import com.nexflow.data.store.StoreCompatibility
import com.nexflow.data.store.StoreInstallError
import com.nexflow.data.store.StoreListing
import com.nexflow.data.store.StoreProblem
import com.nexflow.data.webHost
import com.nexflow.ui.common.NexMenu
import com.nexflow.ui.common.NexMenuItem
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsGroup
import com.nexflow.ui.common.SettingsGroupScope
import com.nexflow.ui.common.SettingsItem
import com.nexflow.ui.common.SettingsTopAppBar
import com.nexflow.ui.common.startOrExplain
import com.nexflow.ui.flows.detail.ConfigDialog
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import io.ktor.http.URLBuilder
import io.ktor.http.takeFrom
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

@Composable
fun StoreDetailScreen(
    onBack: () -> Unit,
    onInstalled: (flowId: String) -> Unit,
    vm: StoreDetailViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val copies by vm.installedCopies.collectAsStateWithLifecycle()
    val updates by vm.updates.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.installed.collect(onInstalled) }
    val locale = LocalConfiguration.current.locales[0]
    StoreDetailContent(
        slug = vm.slug,
        state = state,
        installedCopies = copies,
        onBack = onBack,
        onRetry = vm::load,
        onSetupValue = vm::setSetupValue,
        onInstall = { vm.install(locale) },
        updates = updates,
        onUpdate = { vm.update(it, locale) },
        onInstallAsNewCopy = { vm.installAsNewCopy(it, locale) },
        onDismissNotice = vm::dismissNotice,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun StoreDetailContent(
    slug: String,
    state: StoreDetailState,
    installedCopies: Int,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onSetupValue: (id: String, value: String) -> Unit,
    onInstall: () -> Unit,
    updates: List<CopyUpdate> = emptyList(),
    onUpdate: (flowId: String) -> Unit = {},
    onInstallAsNewCopy: (flowId: String) -> Unit = {},
    onDismissNotice: () -> Unit = {},
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val entry = state.entry
    val text = entry?.let { StoreListing.text(it.languages, locale) }
    var menuOpen by remember { mutableStateOf(false) }
    var confirmAgain by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val use = remember(state.flow, state.meta, locale) { state.flow?.let { screenUse(context, it, state.meta, locale) } }
    val screenHint = screenTextHint(context, use)
    val install = { if (installedCopies > 0) confirmAgain = true else onInstall() }
    // The button is always in reach, what came of pressing it is said at the top.
    LaunchedEffect(state.notice, state.installError) {
        if (hasResult(state)) scroll.animateScrollTo(0)
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = SettingsDefaults.pageColor,
        topBar = {
            SettingsTopAppBar(
                text?.text?.title ?: slug,
                scrollBehavior,
                onBack = onBack,
                actions = {
                    if (entry != null) {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Outlined.MoreVert, contentDescription = stringResource(R.string.store_more))
                        }
                        NexMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            items = listOf(
                                NexMenuItem(
                                    text = stringResource(R.string.store_report),
                                    icon = Icons.Outlined.Flag,
                                    onClick = {
                                        menuOpen = false
                                        context.startOrExplain(reportIntent(entry.slug, entry.version))
                                    },
                                ),
                            ),
                        )
                    }
                },
            )
        },
        bottomBar = {
            val copy = updates.singleOrNull()
            when {
                entry == null || (state.loading && state.meta == null) -> Unit
                state.problem != null && state.meta == null ->
                    BottomAction(stringResource(R.string.action_retry), enabled = true, onClick = onRetry)
                copy != null -> BottomAction(updateLabel(state, copy), state.canUpdate(copy)) { onUpdate(copy.flowId) }
                // Several copies: each has its own tile, and one button could not say which it means.
                updates.isEmpty() -> BottomAction(installLabel(state, installedCopies), state.canInstall, install)
            }
        },
    ) { innerPadding ->
        if (entry == null || (state.loading && state.meta == null)) {
            Box(Modifier.fillMaxSize().padding(innerPadding), contentAlignment = Alignment.Center) {
                if (state.loading) {
                    LoadingIndicator()
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(stringResource(problemText(state.problem ?: StoreProblem.MALFORMED)))
                        TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
                    }
                }
            }
            return@Scaffold
        }

        Column(
            // Before the scroll, so the last tiles stop above the button instead of under it.
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(scroll)
                .padding(bottom = 16.dp),
        ) {
            // First what stands in the way or has just happened: it decides whether the rest matters.
            Verdict(state)
            SettingsGroup(title = null, modifier = GroupGap) {
                // Plain text on purpose: a description is written by a stranger, so nothing in it is a link or markup.
                text?.text?.description?.takeIf { it.isNotBlank() }?.let { item { shapes -> SettingsItem(shapes, title = it) } }
                item { shapes ->
                    val original = text?.language?.takeIf { it != StoreListing.storeLanguage(locale) }
                    SettingsItem(
                        shapes = shapes,
                        title = stringResource(R.string.store_author_version, entry.author, entry.version),
                        summary = listOfNotNull(
                            stringResource(R.string.store_official).takeIf { entry.official },
                            original?.let {
                                stringResource(R.string.store_original_language, Locale.forLanguageTag(it).getDisplayName(locale))
                            },
                        ).joinToString(" · ").ifEmpty { null },
                        leading = {
                            if (entry.official) {
                                Icon(Icons.Outlined.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            } else {
                                Icon(Icons.Outlined.Person, contentDescription = null)
                            }
                        },
                    )
                }
            }

            UpdateSection(
                updates = updates,
                state = state,
                storeVersion = entry.version,
                locale = locale,
                screenHint = screenHint,
                onEditField = { editing = it },
                onUpdate = onUpdate,
            )

            // What it does on screen is said below, next to the apps it does it in.
            val risks = remember(entry.risks, state.flow, use) {
                riskLines(context, entry.risks.filterNot { use != null && isScreenVerb(it) }, state.flow)
            }
            SettingsGroup(title = stringResource(R.string.store_risks_title)) {
                risks.forEach { (icon, line) ->
                    item { shapes -> SettingsItem(shapes, title = line, leading = { Icon(icon, contentDescription = null) }) }
                }
            }
            use?.let { ScreenUseSection(it) }
            SettingsGroup(title = stringResource(R.string.store_permissions_title)) {
                state.missingPermissions.forEach { permission ->
                    item { shapes ->
                        SettingsItem(shapes, title = permission, leading = { Icon(Icons.Outlined.Lock, contentDescription = null) })
                    }
                }
            }

            // With a copy to update, the button below is for that. Installing another one is a separate
            // thing to do, kept together with what it asks for. What the update asks is not asked again:
            // one answer serves both.
            val another = updates.isNotEmpty() && state.meta != null
            val askedAbove = updates.flatMap { copy -> copy.newFields.map { it.id } }
            val fields = state.meta?.setup.orEmpty().filter { it.id !in askedAbove }
            SettingsGroup(
                title = if (fields.isEmpty()) null else stringResource(R.string.store_setup_title),
                modifier = if (fields.isEmpty()) GroupGap else Modifier,
            ) {
                fields.forEach { field ->
                    setupItem(field, state.setupValues[field.id].orEmpty(), locale, screenHint) { editing = field.id }
                }
                if (another) {
                    item { shapes ->
                        val left = state.blank(state.meta?.setup.orEmpty())
                        SettingsItem(
                            shapes = shapes,
                            title = stringResource(if (state.installing) R.string.store_installing else R.string.store_install_another),
                            summary = if (left > 0) stringResource(R.string.store_install_pending, left) else null,
                            leading = { ActionIcon(Icons.Outlined.Add, state.canInstall) },
                            enabled = state.canInstall,
                            onClick = install,
                        )
                    }
                }
            }
            StepIntro(stringResource(R.string.store_install_note))
        }
    }

    (state.notice as? UpdateNotice.Modified)?.let { modified ->
        ModifiedCopyDialog(
            onSaveCopy = { onDismissNotice(); onInstallAsNewCopy(modified.flowId) },
            onKeepMine = onDismissNotice,
        )
    }

    if (confirmAgain) {
        AlertDialog(
            onDismissRequest = { confirmAgain = false },
            title = { Text(stringResource(R.string.store_install_again_title)) },
            text = { Text(stringResource(R.string.store_install_again_body)) },
            confirmButton = {
                TextButton(onClick = { confirmAgain = false; onInstall() }) { Text(stringResource(R.string.store_install)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmAgain = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    val meta = state.meta
    val field = meta?.setup?.find { it.id == editing }
    if (field != null && state.flow != null) {
        ConfigDialog(
            title = setupLabel(field, locale),
            fields = remember(field, state.flow, screenHint) { setupInput(context, state.flow, field, locale, screenHint) },
            initialValues = mapOf(field.target.key to state.setupValues[field.id].orEmpty()),
            // Setup values are typed in, never variables: the installer refuses `{{…}}` here.
            availableVariables = emptyList(),
            onConfirm = { values ->
                onSetupValue(field.id, values[field.target.key].orEmpty())
                editing = null
            },
            onDismiss = { editing = null },
        )
    }
}

private fun hasResult(state: StoreDetailState): Boolean =
    state.installError != null || state.notice is UpdateNotice.Updated || state.notice is UpdateNotice.Failed

/** Why the flow cannot be had here, or what came of the last install or update. Nothing when all is well. */
@Composable
private fun Verdict(state: StoreDetailState) {
    val refused = when {
        state.compatibility != StoreCompatibility.OK && state.entry != null ->
            statusText(StoreItem(state.entry, state.compatibility, null))?.let { stringResource(it.first) }
        state.unreadable -> stringResource(R.string.store_unreadable)
        else -> state.problem?.let { stringResource(problemText(it)) }
    }
    refused?.let { StatusCard(it, ok = false) }
    state.installError?.let { StatusCard(installErrorText(it), ok = false) }
    when (val notice = state.notice) {
        is UpdateNotice.Updated -> {
            StatusCard(stringResource(R.string.store_update_done, notice.version), ok = true)
            if (notice.disabledForChange) {
                SettingsGroup(title = null, modifier = GroupGap) {
                    item { shapes -> NoticeItem(shapes, stringResource(R.string.store_update_disabled_changed), error = true) }
                }
            }
        }
        is UpdateNotice.Failed -> StatusCard(installErrorText(notice.error), ok = false)
        else -> Unit
    }
}

/** Says what is missing rather than being grey for no visible reason: the fields may be further down the page. */
@Composable
private fun installLabel(state: StoreDetailState, installedCopies: Int): String {
    val left = state.blank(state.meta?.setup.orEmpty())
    return when {
        state.installing -> stringResource(R.string.store_installing)
        left > 0 && state.compatibility == StoreCompatibility.OK -> stringResource(R.string.store_install_pending, left)
        installedCopies > 0 -> stringResource(R.string.store_install_another)
        else -> stringResource(R.string.store_install)
    }
}

/** One thing the installer fills in: what is asked, and the answer so far. Tapping it opens the editor's own input. */
internal fun SettingsGroupScope.setupItem(
    field: SetupField,
    value: String,
    locale: Locale,
    screenHint: String,
    onClick: () -> Unit,
) = item { shapes ->
    SettingsItem(
        shapes = shapes,
        title = setupLabel(field, locale),
        summaryContent = {
            Text(
                when {
                    value.isBlank() && !field.required -> stringResource(R.string.store_setup_optional)
                    // "Not filled in" does not help with what to fill in, and this one is not on a list anywhere.
                    value.isBlank() && field.target.kind == SetupField.Target.SCREEN_TEXT -> screenHint
                    value.isBlank() -> stringResource(R.string.store_setup_empty)
                    field.secret -> SECRET_MASK
                    else -> value
                },
                color = if (value.isBlank() && field.required) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        },
        trailing = { Icon(Icons.Outlined.Edit, contentDescription = null) },
        onClick = onClick,
    )
}

internal const val SECRET_MASK = "••••••"

internal fun setupLabel(field: SetupField, locale: Locale): String =
    StoreListing.pick(field.label, locale) ?: field.id

/**
 * The editor's own input for the field the setup takes over (a Wi‑Fi picker for `ssid`, an app
 * picker for `package_name`), so the user fills it in exactly as when building a flow.
 */
internal fun setupInput(
    context: Context,
    flow: FlowJson,
    field: SetupField,
    locale: Locale,
    screenHint: String,
): List<ConfigField> {
    val t = field.target
    if (t.kind == SetupField.Target.SCREEN_TEXT) {
        return listOf(ConfigField.TextInput(t.key, setupLabel(field, locale), hint = screenHint))
    }
    val type = when (t.kind) {
        "trigger" -> flow.triggers.find { it.id == t.item }?.type
        "condition" -> flow.conditions.find { it.id == t.item }?.type
        else -> flow.actions.find { it.id == t.item }?.type
    }
    val fields = runCatching {
        when (t.kind) {
            "trigger" -> TriggerType.valueOf(type!!).info(context).fields
            "condition" -> ConditionType.valueOf(type!!.uppercase()).info(context).fields
            else -> ActionType.valueOf(type!!).info(context).fields
        }
    }.getOrDefault(emptyList())
    // Only the one field, shown unconditionally: its show-when switch belongs to the store's flow.
    val input = fields.firstOrNull { it.key == t.key && it !is ConfigField.InfoText }
    return listOf(
        when (input) {
            is ConfigField.TextInput -> input.copy(showWhenKey = null, showWhenValue = null)
            is ConfigField.AppPicker -> input.copy(showWhenKey = null, showWhenValue = null)
            is ConfigField.DayPicker -> input.copy(showWhenKey = null, showWhenValue = null)
            is ConfigField.ShortcutPicker, is ConfigField.ScreenCoordinatePicker, is ConfigField.CurrentLocationButton, null ->
                ConfigField.TextInput(t.key, input?.label ?: t.key)
            else -> input
        },
    )
}

/** What the flow does that the user should know before installing: risky steps, and where it sends data. */
private fun riskLines(context: Context, risks: List<String>, flow: FlowJson?): List<Pair<ImageVector, String>> {
    val icons = risks.map { type -> runCatching { ActionType.valueOf(type).info(context).icon }.getOrDefault(Icons.Outlined.Warning) }
    val labels = icons.zip(riskLabels(context, risks))
    val hosts = flow?.actions.orEmpty().mapNotNull { action ->
        fun url(key: String) = (action.config[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
        // Each read by the parser that will be given the address; when the host is not certain, all of it is shown.
        when (action.type) {
            "HTTP_REQUEST" -> url("url")?.let { webHost(it) { u -> URLBuilder().takeFrom(u).host } ?: it }
            "OPEN_URL" -> url("url")?.let { webHost(it) { u -> u.toUri().host } ?: it }
            "NOTIFICATION" -> url("tap_url")?.let { webHost(it) { u -> u.toUri().host } ?: it }
            else -> null
        }?.onOneLine()
    }.distinct()
    return labels + hosts.map { Icons.Outlined.Language to context.getString(R.string.store_risk_host, it) }
}

@Composable
internal fun installErrorText(error: StoreInstallError): String = when (error) {
    is StoreInstallError.MissingSetup -> stringResource(R.string.store_install_missing)
    is StoreInstallError.VariableInSetup -> stringResource(R.string.store_install_variable)
    is StoreInstallError.Invalid -> stringResource(R.string.store_install_invalid, error.problems.first())
}

/** Opens the store's report form with the flow already filled in (GitHub issue forms read field ids from the query). */
internal fun reportIntent(slug: String, version: Int): Intent = Intent(
    Intent.ACTION_VIEW,
    "https://github.com/ADSFAaron/nexflow-flow-store/issues/new".toUri().buildUpon()
        .appendQueryParameter("template", "report-flow.yml")
        .appendQueryParameter("title", "Report: $slug")
        .appendQueryParameter("slug", slug)
        .appendQueryParameter("version", version.toString())
        .build(),
)

