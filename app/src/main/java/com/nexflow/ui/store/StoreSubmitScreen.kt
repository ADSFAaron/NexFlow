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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexflow.R
import com.nexflow.core.flowschema.SetupField
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsTopAppBar
import kotlinx.coroutines.launch
import java.io.File

@Composable
fun StoreSubmitScreen(
    onBack: () -> Unit,
    vm: StoreSubmitViewModel = hiltViewModel(),
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Back steps back through the wizard before it leaves it.
    val previous = { if (!vm.back()) onBack() }
    BackHandler(onBack = previous)

    StoreSubmitContent(
        state = state,
        onBack = previous,
        onNext = vm::next,
        onAsk = vm::setAsk,
        onSecret = vm::setSecret,
        onLabel = vm::setLabel,
        onSlug = vm::setSlug,
        onLanguage = vm::setLanguage,
        onTitle = vm::setTitle,
        onDescription = vm::setDescription,
        onTags = vm::setTags,
        onCopyAndOpen = {
            val text = vm.packageText() ?: return@StoreSubmitContent
            copyToClipboard(context, text)
            scope.launch { snackbar.showSnackbar(resources.getString(R.string.store_submit_copied)) }
            context.startActivity(submitIntent(state.slug, state.language))
        },
        onSaveFile = {
            val text = vm.packageText() ?: return@StoreSubmitContent
            shareFile(context, state.slug, text)
        },
        snackbarHost = { SnackbarHost(snackbar) },
    )
}

private fun copyToClipboard(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("NexFlow store submission", text))
}

/** Same folder and provider as "Export": the only place the app's FileProvider shares from. */
private fun shareFile(context: Context, slug: String, text: String) {
    val dir = File(context.cacheDir, "flow_exports").apply { mkdirs() }
    val file = File(dir, "$slug.submission.json").apply { writeText(text) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "application/json"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.name)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, file.name))
}

@Composable
internal fun StoreSubmitContent(
    state: StoreSubmitState,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onAsk: (SetupField.Target, Boolean) -> Unit = { _, _ -> },
    onSecret: (SetupField.Target, Boolean) -> Unit = { _, _ -> },
    onLabel: (SetupField.Target, String) -> Unit = { _, _ -> },
    onSlug: (String) -> Unit = {},
    onLanguage: (String) -> Unit = {},
    onTitle: (String) -> Unit = {},
    onDescription: (String) -> Unit = {},
    onTags: (String) -> Unit = {},
    onCopyAndOpen: () -> Unit = {},
    onSaveFile: () -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = SettingsDefaults.pageColor,
        snackbarHost = snackbarHost,
        topBar = { SettingsTopAppBar(stringResource(R.string.store_submit_title), scrollBehavior, onBack = onBack) },
        bottomBar = {
            if (state.step != SubmitStep.REVIEW) {
                // A bar of its own at the very bottom: solid, so nothing shows through, and clear of
                // the gesture area. The page above ends where it begins (see the padding below).
                Surface(color = SettingsDefaults.pageColor, modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = onNext,
                        enabled = state.loaded && state.canContinue,
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 24.dp, vertical = 12.dp),
                    ) {
                        Text(stringResource(R.string.store_submit_next))
                    }
                }
            }
        },
    ) { innerPadding ->
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                // Before the scroll, not after: padded inside it, the page would still scroll up
                // under the bottom bar and its last cards would be hidden behind the button.
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            Text(
                stringResource(R.string.store_submit_step, state.step.ordinal + 1, SubmitStep.entries.size),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            when (state.step) {
                SubmitStep.FIELDS -> FieldsStep(state, onAsk, onSecret, onLabel)
                SubmitStep.DETAILS -> DetailsStep(state, onSlug, onLanguage, onTitle, onDescription, onTags)
                SubmitStep.REVIEW -> ReviewStep(state, onCopyAndOpen, onSaveFile)
            }
        }
    }
}

@Composable
private fun FieldsStep(
    state: StoreSubmitState,
    onAsk: (SetupField.Target, Boolean) -> Unit,
    onSecret: (SetupField.Target, Boolean) -> Unit,
    onLabel: (SetupField.Target, String) -> Unit,
) {
    Text(
        stringResource(if (state.fields.isEmpty()) R.string.store_submit_fields_none else R.string.store_submit_fields_intro),
        style = MaterialTheme.typography.bodyLarge,
    )
    state.fields.forEach { field ->
        val c = field.candidate
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
                Text("${c.stepType} · ${c.key}", style = MaterialTheme.typography.titleSmall)
                // This phone's own value, shown so the author knows which one it is. It is not in the submission.
                Text(
                    c.value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                )
                SwitchRow(stringResource(R.string.store_submit_ask), field.askInstaller) { onAsk(c.target, it) }
                if (field.askInstaller) {
                    OutlinedTextField(
                        value = field.label,
                        onValueChange = { onLabel(c.target, it) },
                        label = { Text(stringResource(R.string.store_submit_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SwitchRow(stringResource(R.string.store_submit_secret), field.secret) { onSecret(c.target, it) }
                } else {
                    Text(
                        stringResource(R.string.store_submit_keep_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private val LANGUAGES = listOf("en" to "English", "zh-TW" to "繁體中文", "zh-CN" to "简体中文", "ja" to "日本語")

@Composable
private fun DetailsStep(
    state: StoreSubmitState,
    onSlug: (String) -> Unit,
    onLanguage: (String) -> Unit,
    onTitle: (String) -> Unit,
    onDescription: (String) -> Unit,
    onTags: (String) -> Unit,
) {
    Text(stringResource(R.string.store_submit_language), style = MaterialTheme.typography.titleSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LANGUAGES.forEach { (code, name) ->
            FilterChip(selected = state.language == code, onClick = { onLanguage(code) }, label = { Text(name) })
        }
    }
    OutlinedTextField(
        value = state.title,
        onValueChange = onTitle,
        label = { Text(stringResource(R.string.store_submit_name)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.description,
        onValueChange = onDescription,
        label = { Text(stringResource(R.string.store_submit_description)) },
        minLines = 3,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.slug,
        onValueChange = onSlug,
        label = { Text(stringResource(R.string.store_submit_slug)) },
        supportingText = { Text(stringResource(R.string.store_submit_slug_hint)) },
        isError = state.slug.isNotEmpty() && !state.slugValid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = state.tags,
        onValueChange = onTags,
        label = { Text(stringResource(R.string.store_submit_tags)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ReviewStep(state: StoreSubmitState, onCopyAndOpen: () -> Unit, onSaveFile: () -> Unit) {
    val built = state.built
    if (built == null) {
        Text(stringResource(R.string.store_submit_unavailable), color = MaterialTheme.colorScheme.error)
        return
    }
    if (built.ok) {
        Text(stringResource(R.string.store_submit_review_ok), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.store_submit_setup_count, built.submission.meta.setup.size),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (built.risks.isNotEmpty()) {
            Text(
                stringResource(R.string.store_submit_risks, built.risks.joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        Text(
            stringResource(R.string.store_submit_public),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(onClick = onCopyAndOpen, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.store_submit_copy_open))
        }
        OutlinedButton(onClick = onSaveFile, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.store_submit_save_file))
        }
    } else {
        Text(stringResource(R.string.store_submit_review_problems), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
        // The store's own wording, in English: these are the lines its CI would print.
        built.problems.take(MAX_PROBLEMS).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
        if (built.problems.size > MAX_PROBLEMS) {
            Text(
                stringResource(R.string.store_submit_more_problems, built.problems.size - MAX_PROBLEMS),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

private const val MAX_PROBLEMS = 6
