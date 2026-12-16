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
package com.nexflow.ui.about

import java.util.Locale

/** The legal documents in the repo root, each written in Chinese (`X.md`) and English (`X.en.md`). */
internal enum class LegalDocument(val baseName: String) {
    TERMS("TERMS"),
    PRIVACY("PRIVACY"),
}

/**
 * Where [doc] is read in [locale], the app's language. Chinese, in either script, gets the Chinese
 * original; everything else gets the English version, which is the closest one a Japanese reader
 * can read. The documents say the Chinese one prevails when the two differ.
 *
 * blob/master, not main: the default branch is master, and a main link 404s.
 */
internal fun legalDocumentUrl(doc: LegalDocument, locale: Locale): String {
    val file = if (locale.language == "zh") "${doc.baseName}.md" else "${doc.baseName}.en.md"
    return "https://github.com/ADSFAaron/NexFlow/blob/master/$file"
}
