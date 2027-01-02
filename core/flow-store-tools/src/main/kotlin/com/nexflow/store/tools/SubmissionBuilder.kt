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
package com.nexflow.store.tools

import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.ScreenTexts
import com.nexflow.core.flowschema.SetupField
import com.nexflow.core.flowschema.StoreExport
import com.nexflow.core.flowschema.StoreJson
import com.nexflow.core.flowschema.StoreMeta
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

/**
 * What the app's "Submit to the store" wizard produces, and the check it runs before offering it:
 * the same [StoreValidator] and [DryRun] the store's CI runs, so a package that passes here is not
 * refused there for anything this can see.
 *
 * It cannot see the store itself. Whether the slug is already taken by someone else, or was revoked,
 * is only known to the CI.
 */
class SubmissionBuilder(catalog: FlowCatalog) {
    private val validator = StoreValidator(catalog)

    data class Draft(
        val slug: String,
        val language: String,
        val title: String,
        val description: String,
        val tags: List<String>,
        val choices: Map<SetupField.Target, StoreExport.Choice> = emptyMap(),
        /** For every text of the screen steps, what the author decided; see [StoreExport.ScreenText]. */
        val screenChoices: Map<String, StoreExport.ScreenChoice> = emptyMap(),
        val testedOn: StoreMeta.TestedOn? = null,
    )

    /**
     * @property problems empty when the submission would pass `validate` and the dry run.
     * @property risks the high-risk actions the flow uses, which the store lists on its page.
     */
    data class Built(
        val submission: StoreExport.Submission,
        val findings: List<StoreValidator.Finding>,
        val risks: List<String>,
    ) {
        val problems: List<String> get() = findings.map { it.text }
        val ok: Boolean get() = findings.isEmpty()
    }

    fun build(export: FlowJson, draft: Draft): Built {
        val submission = StoreExport.fromExport(
            prepare(export), draft.slug, draft.language, draft.choices, draft.title, draft.description, draft.tags,
            draft.screenChoices, draft.testedOn,
        )
        val report = validator.check(draft.slug, submission.meta, submission.flow)
        val dry = if (report.ok) DryRun.run(submission.meta, submission.flow) else null
        val failedRun = dry?.takeIf { !it.ok }?.let { StoreValidator.Finding("dry run: ${it.message}") }
        return Built(submission, authoring(export, draft) + report.findings + listOfNotNull(failedRun), report.risks)
    }

    /** What the finished submission can no longer show, because making it took it out. */
    private fun authoring(export: FlowJson, draft: Draft): List<StoreValidator.Finding> = buildList {
        export.actions.forEachIndexed { i, a ->
            if (a.origin?.bindingStatus != BindingStatus.NEEDS_BINDING) return@forEachIndexed
            val text = "step ${a.order + 1} (${a.type}): choose what it acts on first"
            add(StoreValidator.Finding(text, StoreValidator.Reason.NEEDS_TARGET, "action", i, a.type))
        }
        ScreenTexts.texts(export).filter { it.value !in draft.screenChoices }.forEach {
            add(StoreValidator.Finding("\"${it.value}\": decide whether this text on screen may be public"))
        }
        val removed = draft.screenChoices.filterValues { it.what == StoreExport.ScreenText.REMOVE }.keys
        if (removed.isNotEmpty() && ScreenTexts.without(export, removed) == null) {
            val names = removed.joinToString { "\"$it\"" }
            add(StoreValidator.Finding("$names: cannot be left out, a step would have nothing to find its place by"))
        }
    }

    /**
     * The store wants every step's id to be a UUID. The app makes them that way, but a flow imported
     * from MacroDroid keeps its numeric ones, which is harmless on the phone and refused here. The
     * replacement is derived from the old id, so submitting twice gives the same flow.
     *
     * Call this first and take [StoreExport.candidates] from its result: a choice is addressed by
     * the step's id, so choices made against the old ids would match nothing in the new flow.
     */
    fun prepare(flow: FlowJson): FlowJson {
        fun fix(id: String): String {
            if (UUID.matches(id)) return id
            // Derived from a hash, then marked version 4: that is the shape the validator accepts.
            val hash = java.util.UUID.nameUUIDFromBytes("${flow.id}/$id".toByteArray())
            val msb = (hash.mostSignificantBits and 0xFFFFFFFFFFFF0FFFUL.toLong()) or 0x0000000000004000L
            return java.util.UUID(msb, hash.leastSignificantBits).toString()
        }
        return flow.copy(
            triggers = flow.triggers.map { it.copy(id = fix(it.id)) },
            conditions = flow.conditions.map { it.copy(id = fix(it.id)) },
            actions = flow.actions.map { it.copy(id = fix(it.id)) },
        )
    }

    companion object {
        private val UUID = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
        private val pretty = Json(StoreJson.json) { prettyPrint = true }

        /**
         * The text the store's "Submit a flow" form accepts in its Flow field:
         * `{ "flow": …, "meta": … }`, which the submission bot reads as already in store form.
         */
        fun packageText(submission: StoreExport.Submission): String {
            val root = JsonObject(
                mapOf(
                    "flow" to Json.parseToJsonElement(FlowSerializer.encode(submission.flow)),
                    "meta" to StoreJson.json.encodeToJsonElement(StoreMeta.serializer(), submission.meta),
                ),
            )
            return pretty.encodeToString(JsonObject.serializer(), root)
        }
    }
}
