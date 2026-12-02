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
package com.nexflow.service

import com.nexflow.core.flowschema.NexArchive
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.core.flowschema.NexArchiveSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/** All text in the archive is available before the user chooses an export destination. */
internal class RunDiagnostic(
    private val frozenFlow: String,
    private val run: JsonObject,
    private val steps: List<JsonObject>,
) {
    val entries: Map<String, String> by lazy {
        linkedMapOf(
            "flow.json" to frozenFlow,
            "run.json" to pretty.encodeToString(JsonObject.serializer(), run),
            "steps.jsonl" to steps.joinToString("\n", postfix = if (steps.isEmpty()) "" else "\n") { it.toString() },
        )
    }

    fun write(destination: File) {
        val parent = checkNotNull(destination.absoluteFile.parentFile)
        val work = Files.createTempDirectory(parent.toPath(), "nexdiag-").toFile()
        try {
            val sources = entries.mapValues { (path, text) ->
                val source = File(work, path)
                source.writeText(text)
                val mime = if (path.endsWith(".jsonl")) "application/x-ndjson" else "application/json"
                NexArchiveSource(source, mime)
            }
            NexArchive.write(destination, NexArchiveKind.DIAGNOSTIC, sources)
        } finally {
            work.deleteRecursively()
        }
    }

    companion object {
        private val pretty = Json { prettyPrint = true }

        fun flowRevision(json: String): String =
            MessageDigest.getInstance("SHA-256").digest(json.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }
}
