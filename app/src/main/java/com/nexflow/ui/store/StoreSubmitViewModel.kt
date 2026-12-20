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
import androidx.core.net.toUri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.data.FlowExportDocument
import com.nexflow.data.store.SecretMask
import com.nexflow.data.store.StoreSecrets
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
    val pending: Int get() = fields.count { !it.decided }

    /**
     * Values the author chose to leave in the flow. The store refuses every one of them (a personal
     * value must be empty or a setup field), so the wizard stops here rather than at the last step.
     */
    val kept: Int get() = fields.count { it.decided && !it.askInstaller }

    /** A value the installer is asked for needs a question to be asked with. */
    val labelsFilled: Boolean get() = fields.all { !it.askInstaller || it.label.isNotBlank() }

    val canContinue: Boolean
        get() = when (step) {
            SubmitStep.FIELDS -> pending == 0 && kept == 0 && labelsFilled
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
            val mask = secrets.maskFor(flowId).takeIf { flow.schemaVersion == 1 } ?: SecretMask.NONE
            val document = builder.prepare(FlowExportDocument.of(flow, globals.observeAll().first(), mask))
            export = document
            _state.value = StoreSubmitState(
                loaded = true,
                flowName = flow.name,
                fields = StoreExport.candidates(document).map { SubmitField(it, label = defaultLabelFor(it, ::appName)) },
                slug = slugFrom(flow.name),
                language = languageFor(Locale.getDefault()),
                title = flow.name.take(MAX_TITLE),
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

        /**
         * What the installer is asked for [candidate] until the author words it better. The phone
         * already knows the name of an app it has installed, so that is offered ("Spotify") rather
         * than the key spelled out ("Package name"); a wrong guess is one edit away.
         */
        fun defaultLabelFor(candidate: StoreExport.Candidate, appName: (String) -> String?): String =
            candidate.takeIf { it.key == PACKAGE_KEY }?.let { appName(it.value) }?.take(MAX_LABEL)
                ?: StoreExport.defaultLabel(candidate.key)

        /** A starting slug from the flow's name: ASCII letters and digits only, as the store requires. */
        fun slugFrom(name: String): String {
            val slug = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFKC).lowercase(Locale.ROOT)
                .replace(Regex("[^a-z0-9]+"), "-")
                .trim('-')
                .take(MAX_SLUG)
                .trim('-')
            return slug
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
