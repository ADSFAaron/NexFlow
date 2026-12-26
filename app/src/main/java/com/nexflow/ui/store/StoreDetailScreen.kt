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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedListItem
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
import com.nexflow.data.store.StoreInstallError
import com.nexflow.data.store.StoreListing
import com.nexflow.data.store.StoreProblem
import com.nexflow.data.webHost
import com.nexflow.ui.common.NexMenu
import com.nexflow.ui.common.NexMenuItem
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsTopAppBar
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
                                        context.startActivity(reportIntent(entry.slug, entry.version))
                                    },
                                ),
                            ),
                        )
                    }
                },
            )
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
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (entry.official) {
                    Icon(Icons.Outlined.Verified, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Text(
                        stringResource(R.string.store_official),
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 4.dp, end = 12.dp),
                    )
                }
                Text(
                    stringResource(R.string.store_author_version, entry.author, entry.version),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (text != null && text.language != StoreListing.storeLanguage(locale)) {
                Text(
                    stringResource(R.string.store_original_language, Locale.forLanguageTag(text.language).getDisplayName(locale)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            // Plain text on purpose: a description is written by a stranger, so nothing in it is a link or markup.
            text?.text?.description?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodyLarge) }

            statusText(StoreItem(entry, state.compatibility, null))?.let { (res, _) ->
                Text(stringResource(res), color = MaterialTheme.colorScheme.error)
            }
            if (state.unreadable) Text(stringResource(R.string.store_unreadable), color = MaterialTheme.colorScheme.error)
            state.problem?.let { Text(stringResource(problemText(it)), color = MaterialTheme.colorScheme.error) }

            val risks = remember(entry.risks, state.flow) { riskLines(context, entry.risks, state.flow) }
            if (risks.isNotEmpty()) Section(stringResource(R.string.store_risks_title), risks)
            remember(state.flow, state.meta, locale) { state.flow?.let { screenUse(context, it, state.meta, locale) } }
                ?.let { ScreenUseSection(it) }
            if (state.missingPermissions.isNotEmpty()) {
                Section(stringResource(R.string.store_permissions_title), state.missingPermissions)
            }

            UpdateSection(
                updates = updates,
                state = state,
                storeVersion = entry.version,
                locale = locale,
                onEditField = { editing = it },
                onUpdate = onUpdate,
            )

            val meta = state.meta
            if (meta != null && meta.setup.isNotEmpty()) {
                Text(stringResource(R.string.store_setup_title), style = MaterialTheme.typography.titleMedium)
                Column {
                    meta.setup.forEachIndexed { index, field ->
                        val value = state.setupValues[field.id].orEmpty()
                        SegmentedListItem(
                            onClick = { editing = field.id },
                            shapes = ListItemDefaults.segmentedShapes(index = index, count = meta.setup.size),
                            colors = SettingsDefaults.itemColors(),
                            modifier = Modifier.padding(top = if (index == 0) 0.dp else ListItemDefaults.SegmentedGap),
                            content = { Text(setupLabel(field, locale)) },
                            supportingContent = {
                                Text(
                                    when {
                                        value.isBlank() && !field.required -> stringResource(R.string.store_setup_optional)
                                        value.isBlank() -> stringResource(R.string.store_setup_empty)
                                        field.secret -> SECRET_MASK
                                        else -> value
                                    },
                                    color = if (value.isBlank() && field.required) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            },
                        )
                    }
                }
            }

            state.installError?.let { Text(installErrorText(it), color = MaterialTheme.colorScheme.error) }
            Text(
                stringResource(R.string.store_install_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(
                onClick = { if (installedCopies > 0) confirmAgain = true else onInstall() },
                enabled = state.canInstall,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(if (state.installing) R.string.store_installing else R.string.store_install))
            }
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
            fields = remember(field, state.flow) { setupInput(context, state.flow, field, locale) },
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

@Composable
private fun Section(title: String, lines: List<String>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        lines.forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
    }
}

internal const val SECRET_MASK = "••••••"

internal fun setupLabel(field: SetupField, locale: Locale): String =
    StoreListing.pick(field.label, locale) ?: field.id

/**
 * The editor's own input for the field the setup takes over (a Wi‑Fi picker for `ssid`, an app
 * picker for `package_name`), so the user fills it in exactly as when building a flow.
 */
internal fun setupInput(context: Context, flow: FlowJson, field: SetupField, locale: Locale): List<ConfigField> {
    val t = field.target
    if (t.kind == SetupField.Target.SCREEN_TEXT) {
        return listOf(ConfigField.TextInput(t.key, setupLabel(field, locale), hint = context.getString(R.string.store_setup_screen_text)))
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
private fun riskLines(context: Context, risks: List<String>, flow: FlowJson?): List<String> {
    val labels = risks.map { r -> runCatching { ActionType.valueOf(r).info(context).label }.getOrDefault(r) }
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
    return labels + hosts.map { context.getString(R.string.store_risk_host, it) }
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

