package com.nexflow.testing

import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.core.flowschema.FlowMetadata
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.LegacyFlowUpgrade
import kotlinx.serialization.json.Json

/**
 * A flow document written in the shorter schema 1 shape, as the app reads it today. The app itself
 * no longer imports schema 1; the upgrader only keeps these fixtures readable.
 */
fun decodeV1(document: String): Result<FlowJson> =
    runCatching { LegacyFlowUpgrade.upgrade(Json.decodeFromString<FlowJson>(document)) }

/** For a flow built by hand that has to be stored: the repository wants run settings and needs. */
val testMetadata = FlowMetadata(FlowRequirements("1.8.0", listOf("github", "play"), emptyList()), FlowExecution())
