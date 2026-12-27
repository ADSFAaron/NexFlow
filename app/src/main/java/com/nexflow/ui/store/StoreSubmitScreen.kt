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
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nexflow.R
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.ui.common.NexMenu
import com.nexflow.ui.common.NexMenuItem
import com.nexflow.ui.common.SettingsDefaults
import com.nexflow.ui.common.SettingsGroup
import com.nexflow.ui.common.SettingsGroupScope
import com.nexflow.ui.common.SettingsItem
import com.nexflow.ui.common.SettingsRadioItem
import com.nexflow.ui.common.SettingsSwitchItem
import com.nexflow.ui.common.SettingsTextFieldItem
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
    // One per step. Each step starts at its top, so the title starts large again too: left collapsed
    // by the step before, it would sit small above a page that has not been scrolled.
    val scrollBehavior = key(state.step) { TopAppBarDefaults.exitUntilCollapsedScrollBehavior() }
    val slide = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    Scaffold(
        containerColor = SettingsDefaults.pageColor,
        snackbarHost = snackbarHost,
        topBar = { SettingsTopAppBar(stringResource(R.string.store_submit_title), scrollBehavior, onBack = onBack) },
        bottomBar = {
            if (state.step != SubmitStep.REVIEW) {
                // The button says what is missing, or where it leads: never a bare "Next".
                BottomAction(nextLabel(state), enabled = state.loaded && state.canContinue, onClick = onNext)
            } else if (state.built?.ok == true) {
                BottomAction(stringResource(R.string.store_submit_copy_open), enabled = true, onClick = onCopyAndOpen)
            }
        },
    ) { innerPadding ->
        AnimatedContent(
            targetState = state,
            // By step only: an answer changes the page in place. The page on its way out keeps the
            // state it had, so going back from the review does not flash "nothing to review".
            contentKey = { it.step },
            transitionSpec = {
                val way = if (targetState.step.ordinal >= initialState.step.ordinal) 1 else -1
                (slideInHorizontally(slide) { way * it / 4 } + fadeIn(fade)) togetherWith
                        (slideOutHorizontally(slide) { -way * it / 4 } + fadeOut(fade))
            },
            // Before the scroll, not after: padded inside it, the page would still scroll up
            // under the bottom bar and its last tiles would be hidden behind the button.
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            label = "submit_step",
        ) { shown ->
            // One scroll position per step: the next page would otherwise open as far down as this one was left.
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    // Not the page on its way out: one still gliding would collapse the next step's title.
                    .then(if (shown.step == state.step) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier)
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 16.dp),
            ) {
                StepIndicator(shown.step)
                when (shown.step) {
                    SubmitStep.FIELDS -> {
                        FieldsStep(shown, onAsk, onAskAll, onSecret, onLabel)
                        if (shown.blockers.isEmpty()) ScreenTextsSection(shown, onTextChoice, onPublishRest, onTextSecret, onTextLabel)
                    }
                    SubmitStep.DETAILS -> {
                        DetailsStep(shown, onSlug, onLanguage, onTitle, onDescription, onTags)
                        TestedOnSection(shown, onShareDevice)
                    }
                    SubmitStep.REVIEW -> ReviewStep(shown, onSaveFile)
                }
            }
        }
    }
}

/** The one thing to do next, in the same place on every step: at the bottom, above the keyboard. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun BottomAction(text: String, enabled: Boolean, onClick: () -> Unit) {
    val height = ButtonDefaults.MediumContainerHeight
    // Solid, so nothing shows through, and clear of the gesture area. The page ends where it begins.
    Surface(color = SettingsDefaults.pageColor, modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = onClick,
            shapes = ButtonDefaults.shapesFor(height),
            enabled = enabled,
            contentPadding = ButtonDefaults.contentPaddingFor(height),
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .heightIn(min = height),
        ) {
            Text(text, style = ButtonDefaults.textStyleFor(height), textAlign = TextAlign.Center)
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
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        SubmitStep.entries.forEachIndexed { index, step ->
            val active = step == current
            Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(8.dp)
                        .background(
                            if (step.ordinal <= current.ordinal) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.surfaceContainerHighest,
                            CircleShape,
                        ),
                )
                Text(
                    stringResource(names[index]),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp),
                )
            }
        }
    }
}

/** What a step is about, on the page itself: it speaks for all the groups under it. */
@Composable
internal fun StepIntro(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 12.dp),
    )
}

/** Between groups that have no heading of their own to keep them apart. */
internal val GroupGap = Modifier.padding(top = 16.dp)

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
        StepIntro(stringResource(if (state.fields.isEmpty()) R.string.store_submit_fields_none else R.string.store_submit_fields_intro))
    }
    if (state.fields.any { !it.decided }) {
        SettingsGroup(title = null, modifier = GroupGap) {
            item { shapes ->
                SettingsItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_submit_ask_all),
                    leading = { Icon(Icons.Outlined.DoneAll, contentDescription = null, tint = MaterialTheme.colorScheme.primary) },
                    onClick = onAskAll,
                )
            }
        }
    }

    val context = LocalContext.current
    // Named once for the whole list, because whether a title needs a number depends on the others.
    val candidates = state.fields.map { it.candidate }
    val titles = remember(candidates) { titlesNumbered(context, candidates.map { fieldTitle(context, it) }) }
    state.fields.forEachIndexed { index, field ->
        val c = field.candidate
        val askSelected = field.decided && field.askInstaller
        val keepSelected = field.decided && !field.askInstaller
        SettingsGroup(title = null, modifier = GroupGap.selectableGroup()) {
            item { shapes ->
                SettingsItem(
                    shapes = shapes,
                    title = titles[index],
                    // This phone's own value, shown so the author knows which one it is. It is not in the
                    // submission, unless it is kept: then all of it is shown, since all of it would be public.
                    summaryContent = {
                        Text(c.value, maxLines = if (keepSelected) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                    },
                    trailing = { AnswerMark(field.decided) },
                )
            }
            item { shapes ->
                SettingsRadioItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_submit_ask),
                    summary = stringResource(R.string.store_submit_ask_hint),
                    selected = askSelected,
                    onClick = { onAsk(c.target, true) },
                )
            }
            item { shapes ->
                SettingsRadioItem(
                    shapes = shapes,
                    title = stringResource(R.string.store_submit_keep),
                    selected = keepSelected,
                    onClick = { onAsk(c.target, false) },
                )
            }
            if (askSelected) {
                questionItems(field.label, { onLabel(c.target, it) }, field.secret, { onSecret(c.target, it) })
            } else if (keepSelected) {
                item { shapes ->
                    NoticeItem(
                        shapes,
                        stringResource(if (c.mayStay) R.string.store_submit_keep_look else R.string.store_submit_keep_warning),
                        error = !c.mayStay,
                    )
                }
            }
        }
    }
}

/** What the installer is asked, and whether their answer is hidden: the same two tiles for a value and for a text. */
internal fun SettingsGroupScope.questionItems(label: String, onLabel: (String) -> Unit, secret: Boolean, onSecret: (Boolean) -> Unit) {
    item { shapes ->
        SettingsTextFieldItem(shapes, value = label, onValueChange = onLabel, label = stringResource(R.string.store_submit_label))
    }
    item { shapes ->
        SettingsSwitchItem(shapes, title = stringResource(R.string.store_submit_secret), checked = secret, onCheckedChange = onSecret)
    }
}

/** On the tile that names a value: a label while it still needs an answer, a check once it has one. */
@Composable
internal fun AnswerMark(decided: Boolean) {
    if (decided) {
        Icon(Icons.Filled.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        return
    }
    Surface(color = MaterialTheme.colorScheme.tertiaryContainer, shape = CircleShape) {
        Text(
            stringResource(R.string.store_submit_undecided),
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

/** Something to know before answering, as a tile of the group it is about. */
@Composable
internal fun NoticeItem(shapes: ListItemShapes, text: String, error: Boolean) {
    SettingsItem(
        shapes = shapes,
        title = text,
        leading = {
            Icon(
                if (error) Icons.Outlined.Warning else Icons.Outlined.Info,
                contentDescription = null,
                tint = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        },
    )
}

private val LANGUAGES = listOf("en" to "English", "zh-TW" to "繁體中文", "zh-CN" to "简体中文", "ja" to "日本語")

private fun languageName(code: String): String = LANGUAGES.firstOrNull { it.first == code }?.second ?: code

/** An English keyboard, and nothing "corrected": these are names, not sentences. */
private val NameKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Ascii,
)

@Composable
private fun DetailsStep(
    state: StoreSubmitState,
    onSlug: (String) -> Unit,
    onLanguage: (String) -> Unit,
    onTitle: (String) -> Unit,
    onDescription: (String) -> Unit,
    onTags: (String) -> Unit,
) {
    SettingsGroup(title = stringResource(R.string.store_submit_details_intro)) {
        item { shapes ->
            SettingsTextFieldItem(shapes, value = state.title, onValueChange = onTitle, label = stringResource(R.string.store_submit_name))
        }
        item { shapes ->
            SettingsTextFieldItem(
                shapes,
                value = state.description,
                onValueChange = onDescription,
                label = stringResource(R.string.store_submit_description),
                singleLine = false,
                minLines = 3,
            )
        }
        item { shapes -> LanguageItem(shapes, state.language, onLanguage) }
        item { shapes ->
            val tags = state.tagResult
            SettingsTextFieldItem(
                shapes,
                value = state.tags,
                onValueChange = onTags,
                label = stringResource(R.string.store_submit_tags),
                isError = !tags.ok,
                singleLine = false,
                keyboardOptions = NameKeyboard,
            ) {
                Text(stringResource(R.string.store_submit_tags_hint))
                // Only when it is not simply what was typed.
                val sent = tags.valid.joinToString(", ")
                if (sent.isNotEmpty() && sent != state.tags.trim()) Text(stringResource(R.string.store_submit_tags_preview, sent))
                if (tags.invalid.isNotEmpty()) {
                    Text(
                        stringResource(R.string.store_submit_tags_bad, tags.invalid.joinToString(", ")),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (tags.tooMany) Text(stringResource(R.string.store_submit_tags_many), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    // Apart from the rest: the texts above can be changed in a later version, this cannot.
    SettingsGroup(title = null, modifier = GroupGap) {
        item { shapes ->
            // Nothing is shown as wrong until something is typed: an empty field gets the explanation instead.
            val problem = state.slugProblem.takeIf { state.slug.isNotBlank() }
            SettingsTextFieldItem(
                shapes,
                value = state.slug,
                onValueChange = onSlug,
                label = stringResource(R.string.store_submit_slug),
                // An example in the empty field: "3–50 lowercase letters" says what is allowed, not what to write.
                placeholder = stringResource(R.string.store_submit_slug_example),
                isError = problem != null,
                keyboardOptions = NameKeyboard,
            ) {
                Text(stringResource(R.string.store_submit_slug_hint))
                if (problem != null) {
                    Text(
                        stringResource(
                            when (problem) {
                                StoreNames.SlugProblem.TOO_SHORT -> R.string.store_submit_slug_short
                                StoreNames.SlugProblem.TOO_LONG -> R.string.store_submit_slug_long
                                StoreNames.SlugProblem.BAD_CHARS -> R.string.store_submit_slug_chars
                            },
                        ),
                        color = MaterialTheme.colorScheme.error,
                    )
                } else if (state.slug.isNotBlank() && state.slugFinal != state.slug) {
                    Text(stringResource(R.string.store_submit_slug_preview, state.slugFinal))
                }
            }
        }
    }
}

/** One tile and a menu: the phone's language is nearly always right, so four chips were a lot of page for it. */
@Composable
private fun LanguageItem(shapes: ListItemShapes, language: String, onLanguage: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        SettingsItem(
            shapes = shapes,
            title = stringResource(R.string.store_submit_language),
            summary = languageName(language),
            trailing = { Icon(Icons.Outlined.ArrowDropDown, contentDescription = null) },
            onClick = { open = true },
        )
        NexMenu(
            expanded = open,
            onDismissRequest = { open = false },
            items = LANGUAGES.map { (code, name) ->
                NexMenuItem(text = name, selected = code == language, onClick = { open = false; onLanguage(code) })
            },
        )
    }
}

@Composable
private fun ReviewStep(state: StoreSubmitState, onSaveFile: () -> Unit) {
    val built = state.built
    if (built == null) {
        StatusCard(stringResource(R.string.store_submit_unavailable), ok = false)
        return
    }
    if (!built.ok) {
        Problems(built.problems)
        return
    }
    StatusCard(stringResource(R.string.store_submit_review_ok), ok = true)

    // Everything from here on is read from the finished submission rather than from the answers, so
    // it is what will be public.
    val meta = built.submission.meta
    val context = LocalContext.current
    val separator = stringResource(R.string.store_screen_separator)
    val texts = remember(built) {
        ScreenTexts.uses(built.submission.flow).map { it.value }.filter { ScreenTexts.placeholderId(it) == null }.distinct()
    }
    val shown = meta.languages.entries.firstOrNull()
    SettingsGroup(title = stringResource(R.string.store_submit_review_public), footer = stringResource(R.string.store_submit_public)) {
        if (shown != null) {
            item { shapes ->
                SettingsItem(shapes, title = shown.value.title, summary = shown.value.description.ifBlank { null })
            }
        }
        fact(R.string.store_submit_slug, meta.slug)
        fact(R.string.store_submit_review_tags, meta.tags.joinToString(separator))
        fact(R.string.store_risks_title, actionLabels(context, built.risks).joinToString(separator))
        fact(R.string.store_submit_apps, state.apps.joinToString(separator))
        fact(R.string.store_submit_texts_title, texts.joinToString(separator))
        item { shapes ->
            SettingsItem(
                shapes = shapes,
                title = stringResource(R.string.store_submit_review_setup),
                summary = meta.setup.joinToString(separator) { it.label.values.firstOrNull() ?: it.id }
                    .ifEmpty { stringResource(R.string.store_submit_review_setup_none) },
            )
        }
        meta.testedOn?.let { tested ->
            item { shapes ->
                SettingsItem(shapes, title = stringResource(R.string.store_submit_tested), summary = testedOnText(tested, currentLocale()))
            }
        }
    }
    if (state.texts.any { it.choice == StoreExport.ScreenText.REMOVE }) {
        SettingsGroup(title = null, modifier = GroupGap) {
            item { shapes -> NoticeItem(shapes, stringResource(R.string.store_submit_try_again), error = false) }
        }
    }
    // What the button does, before it is pressed: it copies, then leaves the app for a web form.
    SettingsGroup(title = stringResource(R.string.store_submit_review_how)) {
        listOf(
            R.string.store_submit_review_how_copy,
            R.string.store_submit_review_how_paste,
            R.string.store_submit_review_how_send,
        ).forEachIndexed { index, text ->
            item { shapes -> SettingsItem(shapes, title = stringResource(text), leading = { StepNumber(index + 1) }) }
        }
    }
    SettingsGroup(title = null, modifier = GroupGap) {
        item { shapes ->
            SettingsItem(
                shapes = shapes,
                title = stringResource(R.string.store_submit_save_file),
                leading = { Icon(Icons.Outlined.Save, contentDescription = null) },
                onClick = onSaveFile,
            )
        }
    }
}

/** One fact about the submission; nothing at all when there is nothing to say. */
private fun SettingsGroupScope.fact(title: Int, value: String) {
    if (value.isEmpty()) return
    item { shapes -> SettingsItem(shapes, title = stringResource(title), summary = value) }
}

@Composable
private fun StepNumber(number: Int) {
    // Derived from the text size, so the number never outgrows its circle at a large font scale.
    val circle = with(LocalDensity.current) { (MaterialTheme.typography.labelLarge.fontSize * 2f).toDp() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.size(circle).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
    ) {
        Text("$number", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

/** The verdict, the first thing on the page: a colour of its own, since the tiles under it are only its details. */
@Composable
private fun StatusCard(text: String, ok: Boolean) {
    Surface(
        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
        shape = MaterialTheme.shapes.extraLarge,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.padding(20.dp),
        ) {
            Icon(if (ok) Icons.Outlined.CheckCircle else Icons.Outlined.Warning, contentDescription = null)
            Text(text, style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun Problems(problems: List<String>) {
    StatusCard(stringResource(R.string.store_submit_review_problems), ok = false)
    val more = problems.size - MAX_PROBLEMS
    // The store's own wording, in English: these are the lines its CI would print.
    SettingsGroup(
        title = null,
        modifier = GroupGap,
        footer = if (more > 0) stringResource(R.string.store_submit_more_problems, more) else null,
    ) {
        problems.take(MAX_PROBLEMS).forEach { problem -> item { shapes -> SettingsItem(shapes, title = problem) } }
    }
}

private const val MAX_PROBLEMS = 6
