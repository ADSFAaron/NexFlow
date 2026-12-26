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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexflow.R
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreExport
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
        onAskAll = vm::askForAll,
        onSecret = vm::setSecret,
        onLabel = vm::setLabel,
        onTextChoice = vm::setTextChoice,
        onPublishRest = vm::publishRest,
        onTextSecret = vm::setTextSecret,
        onTextLabel = vm::setTextLabel,
        onShareDevice = vm::setShareDevice,
        onSlug = vm::setSlug,
        onLanguage = vm::setLanguage,
        onTitle = vm::setTitle,
        onDescription = vm::setDescription,
        onTags = vm::setTags,
        onCopyAndOpen = {
            val text = vm.packageText() ?: return@StoreSubmitContent
            copyToClipboard(context, text)
            scope.launch { snackbar.showSnackbar(resources.getString(R.string.store_submit_copied)) }
            context.startActivity(submitIntent(state.slugFinal, state.language))
        },
        onSaveFile = {
            val text = vm.packageText() ?: return@StoreSubmitContent
            shareFile(context, state.slugFinal, text)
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
    onAskAll: () -> Unit = {},
    onSecret: (SetupField.Target, Boolean) -> Unit = { _, _ -> },
    onLabel: (SetupField.Target, String) -> Unit = { _, _ -> },
    onTextChoice: (String, StoreExport.ScreenText) -> Unit = { _, _ -> },
    onPublishRest: () -> Unit = {},
    onTextSecret: (String, Boolean) -> Unit = { _, _ -> },
    onTextLabel: (String, String) -> Unit = { _, _ -> },
    onShareDevice: (Boolean) -> Unit = {},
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
                        // The button says what is missing, or where it leads: never a bare "Next".
                        Text(nextLabel(state), textAlign = TextAlign.Center)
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
                // One per step: the next page would otherwise open as far down as this one was left.
                .verticalScroll(key(state.step) { rememberScrollState() })
                .padding(horizontal = 24.dp, vertical = 8.dp),
        ) {
            StepIndicator(state.step)
            when (state.step) {
                SubmitStep.FIELDS -> {
                    FieldsStep(state, onAsk, onAskAll, onSecret, onLabel)
                    if (state.blockers.isEmpty()) ScreenTextsSection(state, onTextChoice, onPublishRest, onTextSecret, onTextLabel)
                }
                SubmitStep.DETAILS -> {
                    DetailsStep(state, onSlug, onLanguage, onTitle, onDescription, onTags)
                    TestedOnSection(state, onShareDevice)
                }
                SubmitStep.REVIEW -> ReviewStep(state, onCopyAndOpen, onSaveFile)
            }
        }
    }
}

@Composable
private fun nextLabel(state: StoreSubmitState): String = when (state.step) {
    SubmitStep.FIELDS -> when {
        state.blockers.isNotEmpty() -> stringResource(R.string.store_submit_next_blocked)
        state.pending > 0 -> stringResource(R.string.store_submit_next_pending, state.pending)
        state.kept > 0 -> stringResource(R.string.store_submit_next_kept)
        !state.labelsFilled -> stringResource(R.string.store_submit_next_labels)
        else -> stringResource(R.string.store_submit_next_details)
    }
    SubmitStep.DETAILS -> when {
        state.title.isBlank() -> stringResource(R.string.store_submit_next_title)
        !state.slugValid -> stringResource(R.string.store_submit_next_slug)
        !state.tagResult.ok -> stringResource(R.string.store_submit_next_tags)
        else -> stringResource(R.string.store_submit_next_review)
    }
    SubmitStep.REVIEW -> ""
}

/** All the steps by name, so the author sees what comes after this one and how far along they are. */
@Composable
private fun StepIndicator(current: SubmitStep) {
    val names = listOf(
        R.string.store_submit_stage_fields,
        R.string.store_submit_stage_details,
        R.string.store_submit_stage_review,
    )
    // Derived from the text size, so the number never outgrows its circle at a large font scale.
    val circle = with(LocalDensity.current) { (MaterialTheme.typography.labelLarge.fontSize * 2f).toDp() }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        SubmitStep.entries.forEachIndexed { index, step ->
            val done = step.ordinal < current.ordinal
            val active = step == current
            val container = when {
                active -> MaterialTheme.colorScheme.primary
                done -> MaterialTheme.colorScheme.secondaryContainer
                else -> MaterialTheme.colorScheme.surfaceContainerHighest
            }
            val content = when {
                active -> MaterialTheme.colorScheme.onPrimary
                done -> MaterialTheme.colorScheme.onSecondaryContainer
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            }
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                Box(modifier = Modifier.size(circle).background(container, CircleShape), contentAlignment = Alignment.Center) {
                    if (done) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = content, modifier = Modifier.size(circle / 2))
                    } else {
                        Text("${index + 1}", style = MaterialTheme.typography.labelLarge, color = content)
                    }
                }
                Text(
                    stringResource(names[index]),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun FieldsStep(
    state: StoreSubmitState,
    onAsk: (SetupField.Target, Boolean) -> Unit,
    onAskAll: () -> Unit,
    onSecret: (SetupField.Target, Boolean) -> Unit,
    onLabel: (SetupField.Target, String) -> Unit,
) {
    if (state.blockers.isNotEmpty()) {
        // Said before anything is asked: no answer below would make the store take it.
        Problems(state.blockers)
        return
    }
    if (state.fields.isNotEmpty() || state.total == 0) {
        Text(
            stringResource(if (state.fields.isEmpty()) R.string.store_submit_fields_none else R.string.store_submit_fields_intro),
            style = MaterialTheme.typography.bodyLarge,
        )
    }
    if (state.total == 0) return

    val decided = state.total - state.pending
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.store_submit_progress, decided, state.total),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        LinearProgressIndicator(progress = { decided.toFloat() / state.total }, modifier = Modifier.fillMaxWidth())
    }
    if (state.fields.any { !it.decided }) {
        OutlinedButton(onClick = onAskAll, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.store_submit_ask_all), textAlign = TextAlign.Center)
        }
    }

    val context = LocalContext.current
    // Named once for the whole list, because whether a title needs a number depends on the others.
    val candidates = state.fields.map { it.candidate }
    val titles = remember(candidates) { titlesNumbered(context, candidates.map { fieldTitle(context, it) }) }
    state.fields.forEachIndexed { index, field ->
        val c = field.candidate
        val title = titles[index]
        val askSelected = field.decided && field.askInstaller
        val keepSelected = field.decided && !field.askInstaller
        Card(
            // An undecided value is outlined, so what still needs an answer stands out from the rest.
            border = if (field.decided) null else BorderStroke(2.dp, MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                    if (!field.decided) {
                        Text(
                            stringResource(R.string.store_submit_undecided),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                // This phone's own value, shown so the author knows which one it is. It is not in the
                // submission, unless it is kept: then all of it is shown, since all of it would be public.
                Text(
                    c.value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = if (keepSelected) Int.MAX_VALUE else 2,
                    overflow = TextOverflow.Ellipsis,
                )
                ChoiceRow(
                    selected = askSelected,
                    title = stringResource(R.string.store_submit_ask),
                    hint = stringResource(R.string.store_submit_ask_hint),
                    onClick = { onAsk(c.target, true) },
                )
                ChoiceRow(
                    selected = keepSelected,
                    title = stringResource(R.string.store_submit_keep),
                    hint = null,
                    onClick = { onAsk(c.target, false) },
                )
                if (askSelected) {
                    OutlinedTextField(
                        value = field.label,
                        onValueChange = { onLabel(c.target, it) },
                        label = { Text(stringResource(R.string.store_submit_label)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SwitchRow(stringResource(R.string.store_submit_secret), field.secret) { onSecret(c.target, it) }
                } else if (keepSelected) {
                    Text(
                        stringResource(if (c.mayStay) R.string.store_submit_keep_look else R.string.store_submit_keep_warning),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (c.mayStay) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ChoiceRow(selected: Boolean, title: String, hint: String?, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.Top,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton)
            .padding(vertical = 4.dp),
    ) {
        // The row is the touch target; the button only draws the state.
        RadioButton(selected = selected, onClick = null)
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (hint != null) {
                Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
internal fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
        Text(label, modifier = Modifier.weight(1f).padding(end = 12.dp))
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

private val LANGUAGES = listOf("en" to "English", "zh-TW" to "繁體中文", "zh-CN" to "简体中文", "ja" to "日本語")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailsStep(
    state: StoreSubmitState,
    onSlug: (String) -> Unit,
    onLanguage: (String) -> Unit,
    onTitle: (String) -> Unit,
    onDescription: (String) -> Unit,
    onTags: (String) -> Unit,
) {
    Text(stringResource(R.string.store_submit_details_intro), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.store_submit_language), style = MaterialTheme.typography.titleSmall)
    // A row that wraps: four chips do not fit side by side on a narrow phone, and the last one
    // ended up squeezed to a single column of characters.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    // Nothing is shown as wrong until something is typed: an empty field gets the explanation instead.
    val slugProblem = state.slugProblem.takeIf { state.slug.isNotBlank() }
    OutlinedTextField(
        value = state.slug,
        onValueChange = onSlug,
        label = { Text(stringResource(R.string.store_submit_slug)) },
        // An example in the empty field: "3–50 lowercase letters" says what is allowed, not what to write.
        placeholder = { Text(stringResource(R.string.store_submit_slug_example)) },
        supportingText = {
            Column {
                Text(stringResource(R.string.store_submit_slug_hint))
                when {
                    slugProblem != null -> Text(
                        stringResource(
                            when (slugProblem) {
                                StoreNames.SlugProblem.TOO_SHORT -> R.string.store_submit_slug_short
                                StoreNames.SlugProblem.TOO_LONG -> R.string.store_submit_slug_long
                                StoreNames.SlugProblem.BAD_CHARS -> R.string.store_submit_slug_chars
                            },
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                    state.slug.isNotBlank() -> Text(stringResource(R.string.store_submit_slug_preview, state.slugFinal))
                }
            }
        },
        isError = slugProblem != null,
        singleLine = true,
        // An English keyboard, and nothing "corrected": this is a name, not a sentence.
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
    val tags = state.tagResult
    OutlinedTextField(
        value = state.tags,
        onValueChange = onTags,
        label = { Text(stringResource(R.string.store_submit_tags)) },
        supportingText = {
            Column {
                Text(stringResource(R.string.store_submit_tags_hint))
                if (tags.valid.isNotEmpty()) {
                    Text(stringResource(R.string.store_submit_tags_preview, tags.valid.joinToString(", ")))
                }
                if (tags.invalid.isNotEmpty()) {
                    Text(
                        stringResource(R.string.store_submit_tags_bad, tags.invalid.joinToString(", ")),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (tags.tooMany) {
                    Text(stringResource(R.string.store_submit_tags_many), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        isError = !tags.ok,
        minLines = 1,
        keyboardOptions = KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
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
                stringResource(R.string.store_submit_risks, actionLabels(LocalContext.current, built.risks).joinToString(stringResource(R.string.store_screen_separator))),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        val separator = stringResource(R.string.store_screen_separator)
        // Read from the finished submission rather than the answers, so it is what will be public.
        val texts = remember(built) {
            ScreenTexts.uses(built.submission.flow).map { it.value }.filter { ScreenTexts.placeholderId(it) == null }.distinct()
        }
        if (texts.isNotEmpty()) {
            Text(stringResource(R.string.store_submit_public_texts, texts.joinToString(separator)), style = MaterialTheme.typography.bodyMedium)
        }
        if (state.texts.any { it.choice == StoreExport.ScreenText.REMOVE }) {
            Text(stringResource(R.string.store_submit_try_again), style = MaterialTheme.typography.bodyMedium)
        }
        Text(
            stringResource(R.string.store_submit_public),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // What the button does, before it is pressed: it copies, then leaves the app for a web form.
        Text(
            stringResource(R.string.store_submit_review_steps),
            style = MaterialTheme.typography.bodyMedium,
        )
        Button(onClick = onCopyAndOpen, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.store_submit_copy_open))
        }
        OutlinedButton(onClick = onSaveFile, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.store_submit_save_file))
        }
    } else {
        Problems(built.problems)
    }
}

@Composable
private fun Problems(problems: List<String>) {
    Text(stringResource(R.string.store_submit_review_problems), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.error)
    // The store's own wording, in English: these are the lines its CI would print.
    problems.take(MAX_PROBLEMS).forEach { Text("• $it", style = MaterialTheme.typography.bodyMedium) }
    if (problems.size > MAX_PROBLEMS) {
        Text(
            stringResource(R.string.store_submit_more_problems, problems.size - MAX_PROBLEMS),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

private const val MAX_PROBLEMS = 6
