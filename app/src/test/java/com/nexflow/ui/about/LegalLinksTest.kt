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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.util.Locale

class LegalLinksTest {

    private fun fileOf(url: String) = url.substringAfterLast('/')

    @Test
    fun `Chinese in either script opens the Chinese original`() {
        for (tag in listOf("zh-TW", "zh-CN", "zh-Hant-TW", "zh")) {
            val locale = Locale.forLanguageTag(tag)
            assertEquals("TERMS.md", fileOf(legalDocumentUrl(LegalDocument.TERMS, locale)), tag)
            assertEquals("PRIVACY.md", fileOf(legalDocumentUrl(LegalDocument.PRIVACY, locale)), tag)
        }
    }

    @Test
    fun `every other language opens the English version`() {
        for (tag in listOf("en", "en-US", "ja-JP", "fr")) {
            val locale = Locale.forLanguageTag(tag)
            assertEquals("TERMS.en.md", fileOf(legalDocumentUrl(LegalDocument.TERMS, locale)), tag)
            assertEquals("PRIVACY.en.md", fileOf(legalDocumentUrl(LegalDocument.PRIVACY, locale)), tag)
        }
    }

    @Test
    fun `links point at master, where the default branch is`() {
        val url = legalDocumentUrl(LegalDocument.PRIVACY, Locale.ENGLISH)
        assertTrue(url.startsWith("https://github.com/ADSFAaron/NexFlow/blob/master/"), url)
    }

    /** A renamed or missing document would otherwise only show up as a 404 in the app. */
    @Test
    fun `every linked document exists in the repo root`() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }
        for (doc in LegalDocument.entries) {
            for (tag in listOf("zh-TW", "en")) {
                val name = fileOf(legalDocumentUrl(doc, Locale.forLanguageTag(tag)))
                assertTrue(File(root, name).isFile, "$name is linked from the About screen but missing")
            }
        }
    }
}
