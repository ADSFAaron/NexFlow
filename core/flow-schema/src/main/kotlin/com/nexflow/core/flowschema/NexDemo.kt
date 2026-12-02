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
package com.nexflow.core.flowschema

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files

@Serializable
enum class DemonstrationEventKind {
    @SerialName("window_changed") WINDOW_CHANGED,
    @SerialName("click") CLICK,
    @SerialName("scroll") SCROLL,
    @SerialName("text_changed") TEXT_CHANGED,
}

@Serializable
data class DemonstrationGeometry(
    @SerialName("display_id") val displayId: Int,
    val width: Int,
    val height: Int,
    val rotation: Int,
) {
    init {
        require(displayId >= 0 && width > 0 && height > 0 && rotation in listOf(0, 90, 180, 270))
    }
}

@Serializable
data class DemonstrationEvent(
    @SerialName("elapsed_ms") val elapsedMs: Long,
    @SerialName("package") val packageName: String,
    @SerialName("window_id") val windowId: Int,
    val kind: DemonstrationEventKind,
    val geometry: DemonstrationGeometry? = null,
)

@Serializable
data class DemonstrationSync(
    @SerialName("offset_ms") val offsetMs: Long,
    @SerialName("uncertainty_ms") val uncertaintyMs: Long,
) {
    init {
        require(offsetMs in -MAX_VIDEO_OFFSET_MS..MAX_VIDEO_OFFSET_MS)
        require(uncertaintyMs in 0..MAX_VIDEO_OFFSET_MS)
    }

    private companion object {
        const val MAX_VIDEO_OFFSET_MS = 86_400_000L
    }
}

@Serializable
data class DemonstrationHeader(
    @SerialName("started_uptime_ms") val startedUptimeMs: Long,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("allowed_packages") val allowedPackages: List<String>,
    @SerialName("dropped_events") val droppedEvents: Int,
    val sync: DemonstrationSync?,
)

class DemonstrationCapture internal constructor(
    val header: DemonstrationHeader,
    val events: List<DemonstrationEvent>,
) {
    fun aligned(sync: DemonstrationSync?) = DemonstrationCapture(header.copy(sync = sync), events)

    /** Stage the selected session metadata and events, then verify the common archive. */
    fun writeArchive(destination: File): NexArchiveManifest {
        val parent = checkNotNull(destination.absoluteFile.parentFile)
        val stage = Files.createTempDirectory(parent.toPath(), "nexdemo-").toFile()
        try {
            val headerFile = File(stage, "session.json")
            headerFile.writeText(Json.encodeToString(DemonstrationHeader.serializer(), header))
            val eventFile = File(stage, "events.jsonl")
            eventFile.bufferedWriter().use { writer ->
                for (event in events) {
                    writer.write(Json.encodeToString(DemonstrationEvent.serializer(), event))
                    writer.newLine()
                }
            }
            return NexArchive.write(destination, NexArchiveKind.DEMONSTRATION, mapOf(
                "session.json" to NexArchiveSource(headerFile, "application/json"),
                "events.jsonl" to NexArchiveSource(eventFile, "application/x-ndjson"),
            ))
        } finally {
            stage.deleteRecursively()
        }
    }
}

/** Bounded, explicit capture of semantic events. Platform text, descriptions and node data have no input field. */
class DemonstrationSession(packages: Set<String>, private val startedUptimeMs: Long) {
    private val allowedPackages = packages.toSortedSet()
    private val events = ArrayList<DemonstrationEvent>()
    private var dropped = 0
    private var closed = false

    init {
        require(startedUptimeMs >= 0)
        require(allowedPackages.size in 1..20)
        require(allowedPackages.all { it.length <= 255 && PACKAGE_ID.matches(it) })
    }

    fun isActive(uptimeMs: Long) = !closed && uptimeMs - startedUptimeMs in 0 until MAX_DURATION_MS

    fun record(
        uptimeMs: Long,
        packageName: String,
        windowId: Int,
        kind: DemonstrationEventKind,
        geometry: DemonstrationGeometry? = null,
    ) {
        if (!isActive(uptimeMs) || packageName !in allowedPackages) return
        if (events.size == MAX_EVENTS) {
            if (dropped < Int.MAX_VALUE) dropped++
            return
        }
        val elapsed = uptimeMs - startedUptimeMs
        if (events.lastOrNull()?.let { it.elapsedMs > elapsed } == true) return
        events += DemonstrationEvent(elapsed, packageName, windowId, kind, geometry)
    }

    fun stop(uptimeMs: Long): DemonstrationCapture {
        check(!closed)
        closed = true
        return DemonstrationCapture(
            DemonstrationHeader(
                startedUptimeMs,
                (uptimeMs - startedUptimeMs).coerceIn(0, MAX_DURATION_MS),
                allowedPackages.toList(),
                dropped,
                sync = null,
            ),
            events.toList(),
        )
    }

    companion object {
        private val PACKAGE_ID = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
        const val MAX_DURATION_MS = 30 * 60 * 1_000L
        const val MAX_EVENTS = 3_000
    }
}
