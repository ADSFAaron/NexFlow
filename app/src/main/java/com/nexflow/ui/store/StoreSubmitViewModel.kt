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
import android.os.Build
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.ScreenApps
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreExport.ScreenText
import com.nexflow.core.flowschema.StoreMeta
import com.nexflow.data.FlowExportDocument
import com.nexflow.data.store.StoreListing
import com.nexflow.data.store.StoreSecrets
import com.nexflow.service.FlowRecorder
import com.nexflow.store.tools.StoreValidator
import com.nexflow.store.tools.SubmissionBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale
import javax.inject.Inject

enum class SubmitStep { FIELDS, DETAILS, REVIEW }

/** One personal value in the flow, and what the author decided to do with it. */
data class SubmitField(
    val candidate: StoreExport.Candidate,
    /** Cleared from the submission and asked of whoever installs the flow. */
    val askInstaller: Boolean = true,
    /** Hidden in the installer's screen, in exports and in logs (tokens, keys). */
    val secret: Boolean = candidate.secretByDefault,
    /** What the installer is asked, in the language chosen on the next step. */
    val label: String = StoreExport.defaultLabel(candidate.key),
    /**
     * The author has chosen for this value. [askInstaller] starts at the safe answer, but a value
     * nobody has looked at is not an answer: the wizard will not go on until every one is decided.
     */
    val decided: Boolean = false,
)

data class StoreSubmitState(
    val loaded: Boolean = false,
    val flowName: String = "",
    val step: SubmitStep = SubmitStep.FIELDS,
    val fields: List<SubmitField> = emptyList(),
    /** For a flow that works other apps: every text it looks for or types, and the apps it names. */
    val texts: List<SubmitText> = emptyList(),
    val apps: List<String> = emptyList(),
    /** What the store would refuse whatever is decided here, such as a step with no target yet. */
    val blockers: List<StoreValidator.Finding> = emptyList(),
    /** This phone, as the store page would show it; null when it makes no difference to the flow. */
    val device: StoreMeta.TestedOn? = null,
    val shareDevice: Boolean = true,
    val slug: String = "",
    val language: String = "en",
    val title: String = "",
    val description: String = "",
    val tags: String = "",
    /** The check of the finished submission; set when the author reaches the last step. */
    val built: SubmissionBuilder.Built? = null,
) {
    /** The store name as it will be submitted: what was typed, made into the form the store takes. */
    val slugFinal: String get() = StoreNames.slug(slug)
    val slugProblem: StoreNames.SlugProblem? get() = StoreNames.slugProblem(slug)
    val slugValid: Boolean get() = slugProblem == null

    /** The tags as they will be submitted, and whatever was written that cannot be one. */
    val tagResult: StoreNames.Tags get() = StoreNames.tags(tags)

    /** Values the author has not decided on yet. */
    val pending: Int get() = fields.count { !it.decided } + texts.count { it.choice == null }
    val total: Int get() = fields.size + texts.size

    /** What is published of [device]: the language always, since the texts are in it. */
    val testedOn: StoreMeta.TestedOn? get() = if (shareDevice) device else device?.let { StoreMeta.TestedOn(it.language) }

    /**
     * Values the author chose to leave in the flow. The store refuses every one of them (a personal
     * value must be empty or a setup field), so the wizard stops here rather than at the last step.
     */
    val kept: Int get() = fields.count { it.decided && !it.askInstaller && !it.candidate.mayStay }

    /** A value the installer is asked for needs a question to be asked with. */
    val labelsFilled: Boolean get() = fields.all { !it.askInstaller || it.label.isNotBlank() } &&
            texts.all { it.choice != ScreenText.ASK || it.label.isNotBlank() }

    val canContinue: Boolean
        get() = when (step) {
            SubmitStep.FIELDS -> blockers.isEmpty() && pending == 0 && kept == 0 && labelsFilled
            SubmitStep.DETAILS -> slugValid && title.isNotBlank() && tagResult.ok
            SubmitStep.REVIEW -> false
        }
}

@HiltViewModel
class StoreSubmitViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val flows: FlowRepository,
    private val globals: GlobalVariableRepository,
    private val secrets: StoreSecrets,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {
    private val flowId: String = checkNotNull(savedStateHandle[ARG_FLOW_ID])

    private val _state = MutableStateFlow(StoreSubmitState())
    val state: StateFlow<StoreSubmitState> = _state.asStateFlow()

    private var export: FlowJson? = null
    private val builder = SubmissionBuilder(FlowCatalog.bundled)

    init {
        viewModelScope.launch {
            val flow = flows.getById(flowId) ?: return@launch
            // The same document "Export" shares, so nothing the export keeps back (a store flow's
            // secrets, answers to "ask on run") can reach a public issue through here.
            val mask = secrets.maskFor(flowId)
            val document = builder.prepare(FlowExportDocument.of(flow, globals.observeAll().first(), mask))
            export = document
            // "Recorded 27/12/2026 10:41" says nothing in a store, and its date would become a store
            // name that can never be changed: the author is asked for both instead.
            val name = flow.name.takeUnless { FlowRecorder.isDefaultName(context, it) }.orEmpty()
            val looksAtScreen = ScreenApps.hasScreenSteps(document)
            _state.value = StoreSubmitState(
                loaded = true,
                flowName = flow.name,
                fields = StoreExport.candidates(document).map { SubmitField(it, label = defaultLabelFor(it, fieldTitle(context, it).field, ::appName)) },
                texts = ScreenTexts.texts(document).map { SubmitText(it) },
                apps = ScreenApps.used(document).sorted().map { pkg -> appName(pkg)?.let { "$it ($pkg)" } ?: pkg },
                blockers = if (looksAtScreen) blockersIn(document) else emptyList(),
                device = if (looksAtScreen) thisDevice() else null,
                slug = slugFrom(name),
                language = languageFor(Locale.getDefault()),
                title = name.take(MAX_TITLE),
                description = flow.description,
                // Only the tags the store can take: a flow's own may be in Chinese, which it refuses.
                tags = StoreNames.tags(flow.tags.joinToString(",")).valid.joinToString(", "),
            )
        }
    }

    /** The name this phone shows for [packageName]; null when it isn't installed or can't be seen. */
    private fun appName(packageName: String): String? = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun setAsk(target: SetupField.Target, ask: Boolean) = updateField(target) { it.copy(askInstaller = ask, decided = true) }

    /**
     * The recommended answer for every value not yet decided; each is still shown, and can be changed
     * after. A value the author already answered keeps that answer: "keep mine" is not undone here.
     */
    fun askForAll() = _state.update { s ->
        s.copy(fields = s.fields.map { if (it.decided) it else it.copy(askInstaller = true, decided = true) })
    }

    fun setSecret(target: SetupField.Target, secret: Boolean) = updateField(target) { it.copy(secret = secret) }

    fun setLabel(target: SetupField.Target, label: String) = updateField(target) { it.copy(label = label.take(MAX_LABEL)) }

    private fun updateField(target: SetupField.Target, change: (SubmitField) -> SubmitField) =
        _state.update { s -> s.copy(fields = s.fields.map { if (it.candidate.target == target) change(it) else it }) }

    /** Leaving a text out is only taken when the steps can do without it; see [SubmitText.canRemove]. */
    fun setTextChoice(text: String, choice: ScreenText) = updateTexts {
        if (it.text.value != text || choice == ScreenText.REMOVE && !it.canRemove) it else it.copy(choice = choice)
    }

    /** "The rest are only labels": never says so of a text that looks like the author's own. */
    fun publishRest() = updateTexts {
        if (it.choice == null && !it.text.likelyPersonal) it.copy(choice = ScreenText.PUBLIC) else it
    }

    fun setTextSecret(text: String, secret: Boolean) = updateTexts { if (it.text.value == text) it.copy(secret = secret) else it }

    fun setTextLabel(text: String, label: String) =
        updateTexts { if (it.text.value == text) it.copy(label = label.take(MAX_LABEL)) else it }

    private fun updateTexts(change: (SubmitText) -> SubmitText) = _state.update { s ->
        val texts = s.texts.map(change)
        val document = export ?: return@update s
        // Each can be spared on its own, but two may be each other's only fallback.
        val removed = texts.filter { it.choice == ScreenText.REMOVE }.map { it.text.value }.toSet()
        s.copy(
            texts = texts.map {
                it.copy(canRemove = it.text.removable && ScreenTexts.without(document, removed + it.text.value) != null)
            },
        )
    }

    fun setShareDevice(share: Boolean) = _state.update { it.copy(shareDevice = share) }

    // Twice the limit: what is typed is tidied afterwards (spaces, capitals), so it may run longer.
    fun setSlug(value: String) = _state.update { it.copy(slug = value.take(MAX_SLUG * 2)) }
    fun setLanguage(value: String) = _state.update { it.copy(language = value) }
    fun setTitle(value: String) = _state.update { it.copy(title = value.take(MAX_TITLE)) }
    fun setDescription(value: String) = _state.update { it.copy(description = value.take(MAX_DESCRIPTION)) }
    fun setTags(value: String) = _state.update { it.copy(tags = value) }

    fun next() {
        val s = _state.value
        if (!s.canContinue) return
        _state.value = when (s.step) {
            SubmitStep.FIELDS -> s.copy(step = SubmitStep.DETAILS)
            SubmitStep.DETAILS -> s.copy(step = SubmitStep.REVIEW, built = check(s))
            SubmitStep.REVIEW -> s
        }
    }

    /** @return false when already at the first step, so the screen leaves instead. */
    fun back(): Boolean {
        val s = _state.value
        _state.value = when (s.step) {
            SubmitStep.FIELDS -> return false
            SubmitStep.DETAILS -> s.copy(step = SubmitStep.FIELDS)
            SubmitStep.REVIEW -> s.copy(step = SubmitStep.DETAILS, built = null)
        }
        return true
    }

    /** The check with every open question answered in the way that can cause no problem of its own. */
    private fun blockersIn(document: FlowJson): List<StoreValidator.Finding> = builder.build(
        document,
        SubmissionBuilder.Draft(
            slug = "check-only", language = "en", title = "Check", description = "", tags = emptyList(),
            screenChoices = ScreenTexts.texts(document).associate { it.value to StoreExport.ScreenChoice(ScreenText.PUBLIC) },
            testedOn = StoreMeta.TestedOn("en"),
        ),
    ).findings

    private fun thisDevice() = StoreMeta.TestedOn(
        language = StoreListing.storeLanguage(phoneLocale(context)),
        android = Build.VERSION.RELEASE.takeIf { VERSION.matches(it) },
        brand = Build.BRAND.trim().take(MAX_BRAND).takeIf { it.isNotEmpty() },
    )

    private fun check(s: StoreSubmitState): SubmissionBuilder.Built? {
        val document = export ?: return null
        return builder.build(
            document,
            SubmissionBuilder.Draft(
                slug = s.slugFinal,
                language = s.language,
                title = s.title.trim(),
                description = s.description.trim(),
                tags = s.tagResult.valid,
                choices = s.fields.associate { it.candidate.target to StoreExport.Choice(it.askInstaller, it.secret, it.label) },
                screenChoices = s.texts.mapNotNull { t ->
                    t.choice?.let { t.text.value to StoreExport.ScreenChoice(it, t.secret, t.label) }
                }.toMap(),
                testedOn = s.testedOn,
            ),
        )
    }

    /** The text for the store's form, or null until the submission has passed the check. */
    fun packageText(): String? = _state.value.built?.takeIf { it.ok }?.let { SubmissionBuilder.packageText(it.submission) }

    companion object {
        const val ARG_FLOW_ID = "flowId"
        const val MAX_TITLE = 60
        const val MAX_SLUG = 50
        const val MAX_DESCRIPTION = 2000
        const val MAX_LABEL = 80
        private const val PACKAGE_KEY = "package_name"
        private const val MAX_BRAND = 30
        private val VERSION = Regex("^[0-9]{1,2}(\\.[0-9]{1,2})?$")

        /**
         * What the installer is asked for [candidate] until the author words it better. The phone
         * already knows the name of an app it has installed, so that is offered ("Spotify");
         * otherwise [fieldName], what the editor calls the setting, never the key it is stored under
         * ("Ssid"). A wrong guess is one edit away.
         */
        fun defaultLabelFor(candidate: StoreExport.Candidate, fieldName: String, appName: (String) -> String?): String =
            (candidate.takeIf { it.key == PACKAGE_KEY }?.let { appName(it.value) } ?: fieldName).take(MAX_LABEL)

        /**
         * A starting slug from the flow's name: ASCII letters and digits only, as the store requires.
         * Empty when no letter is left: "2026-12" is allowed, but it is not a name to be stuck with.
         */
        fun slugFrom(name: String): String {
            val slug = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(MAX_SLUG)
                .trim('-')
            return slug.takeIf { s -> s.any { it in 'a'..'z' } }.orEmpty()
        }

        /** Which of the store's four languages [locale] is closest to. */
        fun languageFor(locale: Locale): String = when {
            locale.language == "ja" -> "ja"
            locale.language == "zh" && (locale.country in setOf("TW", "HK", "MO") || locale.script == "Hant") -> "zh-TW"
            locale.language == "zh" -> "zh-CN"
            else -> "en"
        }
    }
}

/**
 * Opens the store's "Submit a flow" form with the slug and language filled in. The form's own
 * `title` field cannot be prefilled: `title` in an address is the issue's title, not the field.
 * The flow itself is far too long for an address, so it goes on the clipboard.
 */
internal fun submitIntent(slug: String, language: String): Intent = Intent(
    Intent.ACTION_VIEW,
    "https://github.com/ADSFAaron/nexflow-flow-store/issues/new".toUri().buildUpon()
        .appendQueryParameter("template", "submit-flow.yml")
        .appendQueryParameter("title", "Submit: $slug")
        .appendQueryParameter("slug", slug)
        .appendQueryParameter("language", language)
        .build(),
)
