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

import kotlinx.serialization.json.Json
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class NexDemoTest {
    @TempDir lateinit var output: File

    @Test
    fun `archive includes only events from the chosen app and preserves explicit video alignment`() {
        val session = DemonstrationSession(setOf("com.nexflow.fixture"), startedUptimeMs = 1_000)
        session.record(999, "com.nexflow.fixture", 1, DemonstrationEventKind.CLICK)
        session.record(1_010, "com.other.app", 2, DemonstrationEventKind.TEXT_CHANGED)
        session.record(1_020, "com.nexflow.fixture", 1, DemonstrationEventKind.WINDOW_CHANGED,
            DemonstrationGeometry(0, 1080, 1920, 0))
        session.record(1_030, "com.nexflow.fixture", 1, DemonstrationEventKind.TEXT_CHANGED)
        val stopped = session.stop(1_050)
        session.record(1_060, "com.nexflow.fixture", 1, DemonstrationEventKind.CLICK)
        assertNull(stopped.header.sync)
        assertFalse(session.isActive(1_060))

        val calibrated = stopped.aligned(DemonstrationSync(offsetMs = -90, uncertaintyMs = 120))
        val archive = File(output, "fixture.nexdemo.zip")
        calibrated.writeArchive(archive)
        NexArchive.verify(archive, output).use { verified ->
            assertEquals(NexArchiveKind.DEMONSTRATION, verified.manifest.kind)
            val header = Json.decodeFromString<DemonstrationHeader>(verified.file("session.json").readText())
            assertEquals(calibrated.header, header)
            val events = verified.file("events.jsonl").readLines().map { Json.decodeFromString<DemonstrationEvent>(it) }
            assertEquals(listOf(DemonstrationEventKind.WINDOW_CHANGED, DemonstrationEventKind.TEXT_CHANGED),
                events.map { it.kind })
            assertEquals(listOf(20L, 30L), events.map { it.elapsedMs })
            assertEquals(DemonstrationGeometry(0, 1080, 1920, 0), events.first().geometry)
        }
    }

    @Test
    fun `session reports dropped events and ends at the capture time limit`() {
        val session = DemonstrationSession(setOf("com.nexflow.fixture"), startedUptimeMs = 0)
        repeat(DemonstrationSession.MAX_EVENTS + 2) { index ->
            session.record(index.toLong(), "com.nexflow.fixture", 1, DemonstrationEventKind.SCROLL)
        }
        assertFalse(session.isActive(DemonstrationSession.MAX_DURATION_MS))
        val capture = session.stop(DemonstrationSession.MAX_DURATION_MS + 5_000)
        assertEquals(DemonstrationSession.MAX_EVENTS, capture.events.size)
        assertEquals(2, capture.header.droppedEvents)
        assertEquals(DemonstrationSession.MAX_DURATION_MS, capture.header.durationMs)
    }
}
