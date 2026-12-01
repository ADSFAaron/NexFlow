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

/** Root fields that travel together when a v2 flow is stored on the device. */
@Serializable
data class FlowMetadata(
    val requirements: FlowRequirements,
    val execution: FlowExecution,
    val assets: List<FlowAsset>,
    val source: FlowSource? = null,
)

@Serializable
data class FlowExecution(
    @SerialName("ui_session") val uiSession: UiSession = UiSession.AUTO,
    @SerialName("queue_timeout_ms") val queueTimeoutMs: Long = 30_000,
    @SerialName("run_timeout_ms") val runTimeoutMs: Long = 300_000,
    @SerialName("pause_expiry_ms") val pauseExpiryMs: Long = 1_800_000,
    @SerialName("allowed_packages") val allowedPackages: List<String> = emptyList(),
)

@Serializable
enum class UiSession { AUTO }

@Serializable
data class FlowAsset(
    val id: String,
    val path: String,
    @SerialName("mime_type") val mimeType: String,
    val sha256: String,
    val width: Int,
    val height: Int,
)

@Serializable
data class FlowSource(
    @SerialName("demonstration_id") val demonstrationId: String? = null,
    @SerialName("video_summary") val videoSummary: String? = null,
    @SerialName("video_sha256") val videoSha256: String? = null,
    val geometry: SourceGeometry? = null,
    @SerialName("generator_version") val generatorVersion: String? = null,
)

@Serializable
data class ActionPolicy(
    val preconditions: List<UiPredicate> = emptyList(),
    val postconditions: List<UiPredicate> = emptyList(),
    /** Omit to use the action definition's default. */
    @SerialName("timeout_ms") val timeoutMs: Long? = null,
    /** Omit for 200 ms, or 0 for a single-shot UI_ASSERT. */
    @SerialName("stable_ms") val stableMs: Long? = null,
    val retry: RetryPolicy = RetryPolicy(),
    @SerialName("on_failure") val onFailure: FailurePolicy = FailurePolicy.STOP,
    @SerialName("resume_preconditions") val resumePreconditions: List<UiPredicate> = emptyList(),
    val evidence: EvidencePolicy = EvidencePolicy.NONE,
) {
    fun stabilityWindowMs(isAssertion: Boolean): Long = stableMs ?: if (isAssertion) 0L else 200L
}

@Serializable
data class RetryPolicy(
    @SerialName("max_attempts") val maxAttempts: Int = 1,
    @SerialName("backoff_ms") val backoffMs: Long = 300,
)

@Serializable
enum class FailurePolicy { STOP, PAUSE_FOR_USER }

@Serializable
enum class EvidencePolicy { NONE, ON_FAILURE, ALL_STEPS }

@Serializable
data class ActionOrigin(
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
    val description: String? = null,
    @SerialName("binding_status") val bindingStatus: BindingStatus,
    @SerialName("evidence_id") val evidenceId: String? = null,
)

@Serializable
enum class BindingStatus { VERIFIED, NEEDS_BINDING }
