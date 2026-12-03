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

import kotlinx.serialization.json.JsonNull

private val packageNamePattern = Regex("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)*")
private val versionPattern = Regex("[0-9]+\\.[0-9]+\\.[0-9]+")
private val sha256Pattern = Regex("[0-9a-f]{64}")
private val assetPathPattern = Regex("assets/(?:[A-Za-z0-9_-][A-Za-z0-9_.-]*/)*[A-Za-z0-9_-][A-Za-z0-9_.-]*")

/** Validates the structured portions of a Flow. The wire-format gate remains in FlowSerializer. */
internal data class ExecutionContract(
    val errors: List<ValidationError>,
    val capabilities: Set<String>,
    val locators: List<LocatorUse>,
)

internal data class LocatorUse(val type: String, val window: WindowKind, val field: String)

internal fun inspectFlowExecution(flow: FlowJson): ExecutionContract =
    ExecutionValidation(flow).inspect()

private class ExecutionValidation(private val flow: FlowJson) {
    private val errors = mutableListOf<ValidationError>()
    private val capabilities = mutableSetOf<String>()
    private val locators = mutableListOf<LocatorUse>()
    private val allowedPackages = flow.execution?.allowedPackages.orEmpty().toSet()
    private val assets = flow.assets.orEmpty()
    private val assetIds = assets.mapTo(hashSetOf(), FlowAsset::id)

    fun inspect(): ExecutionContract {
        validate()
        return ExecutionContract(errors, capabilities, locators)
    }

    private fun validate() {
        if (flow.schemaVersion == 1) {
            check(flow.requirements == null, "requirements", "Requires schema 2")
            check(flow.execution == null, "execution", "Requires schema 2")
            check(flow.assets == null, "assets", "Requires schema 2")
            check(flow.source == null, "source", "Requires schema 2")
            flow.actions.forEachIndexed { index, action ->
                check(action.policy == null, "actions[$index].policy", "Requires schema 2")
                check(action.origin == null, "actions[$index].origin", "Requires schema 2")
            }
            return
        }

        val requirements = flow.requirements
        if (requirements == null) {
            check(false, "requirements", "Required")
        } else {
            check(versionPattern.matches(requirements.minAppVersion), "requirements.min_app_version", "Expected a version such as 1.8.0")
            check(requirements.flavors.isNotEmpty() && requirements.flavors.all { it in setOf("github", "play") },
                "requirements.flavors", "Expected github or play")
            unique(requirements.flavors, "requirements.flavors")
            unique(requirements.capabilities, "requirements.capabilities")
        }

        val execution = flow.execution
        if (execution == null) {
            check(false, "execution", "Required")
        } else {
            range(execution.queueTimeoutMs, 0L..300_000L, "execution.queue_timeout_ms")
            range(execution.runTimeoutMs, 1_000L..3_600_000L, "execution.run_timeout_ms")
            range(execution.pauseExpiryMs, 1_000L..86_400_000L, "execution.pause_expiry_ms")
            unique(execution.allowedPackages, "execution.allowed_packages")
            execution.allowedPackages.forEachIndexed { index, name ->
                check(packageNamePattern.matches(name), "execution.allowed_packages[$index]", "Invalid Android package name")
            }
        }
        check(flow.assets != null, "assets", "Required")
        validateAssets()
        flow.source?.let { source ->
            source.geometry?.let { geometry(it, "source.geometry") }
            source.videoSha256?.let { check(sha256Pattern.matches(it), "source.video_sha256", "Expected lowercase SHA-256") }
        }
        flow.actions.forEachIndexed { index, action -> action(action, "actions[$index]") }
    }

    private fun validateAssets() {
        unique(assets.map(FlowAsset::id), "assets.id")
        unique(assets.map(FlowAsset::path), "assets.path")
        assets.forEachIndexed { index, asset ->
            val path = "assets[$index]"
            check(asset.id.isNotBlank(), "$path.id", "Required")
            check(assetPathPattern.matches(asset.path), "$path.path", "Expected a relative file under assets/")
            check(asset.mimeType in setOf("image/png", "image/jpeg", "image/webp"), "$path.mime_type", "Unsupported image type")
            check(sha256Pattern.matches(asset.sha256), "$path.sha256", "Expected lowercase SHA-256")
            range(asset.width.toLong(), 8L..2048L, "$path.width")
            range(asset.height.toLong(), 8L..2048L, "$path.height")
        }
    }

    private fun action(action: ActionJson, path: String) {
        val policy = action.policy
        if (policy != null) {
            policy.timeoutMs?.let { range(it, 100L..300_000L, "$path.policy.timeout_ms") }
            policy.stableMs?.let { range(it, 0L..5_000L, "$path.policy.stable_ms") }
            range(policy.retry.maxAttempts.toLong(), 1L..3L, "$path.policy.retry.max_attempts")
            range(policy.retry.backoffMs, 0L..5_000L, "$path.policy.retry.backoff_ms")
            predicates(policy.preconditions, "$path.policy.preconditions")
            predicates(policy.postconditions, "$path.policy.postconditions")
            predicates(policy.resumePreconditions, "$path.policy.resume_preconditions")
        }

        val origin = action.origin
        if (origin != null) {
            val start = origin.startMs
            val end = origin.endMs
            check((start == null && end == null) || (start != null && end != null && start >= 0 && end >= start),
                "$path.origin", "Provide an ordered, nonnegative start_ms and end_ms pair")
        }
        if (!V2Actions.contains(action.type)) {
            // Legacy actions have no executor that reads a policy; it would be silently ignored at run time.
            check(policy == null, "$path.policy", "Only UI_* and TEXT_TRANSFORM actions accept a policy")
            return
        }
        val config = try {
            V2Actions.decode(action.type, action.config, "$path.config")
        } catch (error: IllegalArgumentException) {
            errors += ValidationError("$path.config", error.message.orEmpty().ifBlank { "Invalid action parameters" })
            return
        }

        if (config !is TextTransformConfig) capabilities += "ui.foreground"
        val pending = origin?.bindingStatus == BindingStatus.NEEDS_BINDING
        if (config is TargetActionConfig) {
            val field = "$path.config.target"
            val target = config.target
            check(target != null || pending && action.config["target"] != JsonNull, field, "Required")
            target?.let { target(it, field) }
        }

        when (config) {
            is UiLongPressConfig -> {
                capabilities += "ui.gestures"
                range(config.durationMs, 100L..10_000L, "$path.config.duration_ms")
            }
            is UiSetTextConfig -> {
                capabilities += "ui.nodes"
                nodeTarget(config.target, "$path.config.target")
            }
            is UiSetCheckedConfig -> {
                capabilities += "ui.nodes"
                nodeTarget(config.target, "$path.config.target")
            }
            is UiQueryConfig -> query(config, "$path.config")
            is UiWaitConfig, UiAssertConfig -> {
                check(!policy?.preconditions.isNullOrEmpty(), "$path.policy.preconditions", "At least one predicate is required")
                if (config == UiAssertConfig && policy != null) {
                    check(policy.stabilityWindowMs(isAssertion = true) == 0L, "$path.policy.stable_ms", "UI_ASSERT requires 0")
                }
            }
            is UiWaitForUserConfig -> {
                check(config.message.isNotBlank(), "$path.config.message", "Required")
                check(!policy?.resumePreconditions.isNullOrEmpty(), "$path.policy.resume_preconditions", "At least one predicate is required")
            }
            is UiScrollToConfig -> {
                capabilities += "ui.nodes"
                if (config.allowGestureFallback) capabilities += "ui.gestures"
                range(config.maxScrolls.toLong(), 1L..100L, "$path.config.max_scrolls")
                val field = "$path.config.container"
                check(config.container != null || pending && action.config["container"] != JsonNull, field, "Required")
                config.container?.let { target(it, field) }
                nodeTarget(config.container, field)
            }
            is UiGestureConfig -> {
                capabilities += "ui.gestures"
                val field = "$path.config.gesture"
                check(config.gesture != null || pending && action.config["gesture"] != JsonNull, field, "Required")
                config.gesture?.let { gesture(it, field) }
            }
            is TextTransformConfig -> transform(config, "$path.config")
            is UiTapConfig -> {
                if (config.allowCenterTap) capabilities += "ui.gestures"
                val target = config.target
                if (target != null && (listOf(target.primary) + target.alternatives).any { it !is Locator.Node }) {
                    capabilities += "ui.gestures"
                }
            }
            is UiGlobalActionConfig -> capabilities += "ui.global_actions"
        }
    }

    private fun nodeTarget(target: TargetSpec?, path: String) {
        if (target == null) return
        check(target.primary is Locator.Node && target.alternatives.all { it is Locator.Node }, path, "Expected NODE locators")
    }

    private fun query(config: UiQueryConfig, path: String) {
        when (config.source) {
            QuerySource.NODE -> capabilities += "ui.nodes"
            QuerySource.OCR -> capabilities += "ui.screenshot"
        }
        config.target?.let { target ->
            val locators = listOf(target.primary) + target.alternatives
            val sourceMatches = when (config.source) {
                QuerySource.NODE -> locators.all { it is Locator.Node }
                QuerySource.OCR -> locators.all { it is Locator.Ocr }
            }
            check(sourceMatches, "$path.source", "Locators must match the query source")
        }
        check(config.source != QuerySource.OCR || config.property in setOf(QueryProperty.EXISTS, QueryProperty.TEXT),
            "$path.property", "OCR can query existence or text")
        val outputType = if (config.property == QueryProperty.TEXT) "STRING" else "BOOLEAN"
        output(config.outputVariable, outputType, "$path.output_variable")
        config.statusVariable?.let {
            output(it, "STRING", "$path.status_variable")
            check(it != config.outputVariable, "$path.status_variable", "Must differ from output_variable")
        }
    }

    private fun transform(config: TextTransformConfig, path: String) {
        val replaceFields = config.find != null || config.replacement != null
        val parseFields = config.decimalSeparator != null || config.groupingSeparator != null || config.prefix != null || config.suffix != null
        when (config.operation) {
            TextOperation.TRIM -> check(!replaceFields && !parseFields, path, "TRIM uses only input and output_variable")
            TextOperation.REPLACE_LITERAL -> {
                check(!parseFields, path, "REPLACE_LITERAL does not use number parsing fields")
                check(!config.find.isNullOrEmpty(), "$path.find", "Required")
                check(config.replacement != null, "$path.replacement", "Required (may be empty)")
            }
            TextOperation.PARSE_NUMBER -> {
                check(!replaceFields, path, "PARSE_NUMBER does not use replacement fields")
                check(validSeparator(config.decimalSeparator), "$path.decimal_separator", "Expected a single non-digit separator")
                config.groupingSeparator?.let {
                    check(validSeparator(it) && it != config.decimalSeparator,
                        "$path.grouping_separator", "Expected a different non-digit separator")
                }
            }
        }
        val type = if (config.operation == TextOperation.PARSE_NUMBER) "DECIMAL" else "STRING"
        output(config.outputVariable, type, "$path.output_variable")
    }

    private fun validSeparator(separator: String?): Boolean =
        separator?.singleOrNull()?.let { !it.isDigit() && it !in "+-" && !it.isISOControl() } == true

    private fun output(name: String, expectedType: String, path: String) {
        val type = if (name.startsWith("g:")) {
            flow.globalVariables.firstOrNull { it.name == name.removePrefix("g:") }?.type
        } else {
            flow.variables.firstOrNull { it.name == name }?.type
        }
        check(type == expectedType, path, "Expected a declared $expectedType variable")
    }

    private fun predicates(predicates: List<UiPredicate>, path: String) {
        predicates.forEachIndexed { index, predicate ->
            val field = "$path[$index]"
            capabilities += "ui.foreground"
            when (predicate) {
                is UiPredicate.AppForeground -> allowedPackage(predicate.packageName, "$field.package_name")
                is UiPredicate.ForTarget -> target(predicate.target, "$field.target")
                is UiPredicate.RegionStable -> {
                    capabilities += "ui.screenshot"
                    allowedPackage(predicate.packageName, "$field.package_name")
                    region(predicate.roi, "$field.roi")
                }
                UiPredicate.ScreenUnlocked -> Unit
            }
        }
    }

    private fun target(target: TargetSpec, path: String) {
        check(target.occurrence == null || target.occurrence >= 0, "$path.occurrence", "Must be nonnegative")
        locator(target.primary, "$path.primary")
        target.alternatives.forEachIndexed { index, locator ->
            val field = "$path.alternatives[$index]"
            sameWindow(locator, target.primary.packageName, target.primary.window, field)
            locator(locator, field)
        }
    }

    private fun locator(locator: Locator, path: String) {
        allowedPackage(locator.packageName, "$path.package_name")
        val type = when (locator) {
            is Locator.Node -> "NODE"
            is Locator.Ocr -> "OCR"
            is Locator.Image -> "IMAGE"
            is Locator.Point -> "POINT"
        }
        locators += LocatorUse(type, locator.window, path)
        when (locator) {
            is Locator.Node -> node(locator, path, 0)
            is Locator.Ocr -> {
                capabilities += "ui.screenshot"
                capabilities += when (locator.language) {
                    OcrLanguage.ZH -> "ui.ocr.zh"
                    OcrLanguage.LATIN -> "ui.ocr.latin"
                }
                textMatch(locator.text, "$path.text")
                locator.roi?.let { region(it, "$path.roi") }
                locator.anchor?.let {
                    sameWindow(it, locator.packageName, locator.window, "$path.anchor")
                    node(it, "$path.anchor", 0)
                }
            }
            is Locator.Image -> {
                capabilities += "ui.screenshot"
                capabilities += "ui.template"
                check(locator.assetId in assetIds, "$path.asset_id", "Undeclared image asset")
                check(locator.scales.size in 1..10 && locator.scales.all { it.isFinite() && it > 0.0 },
                    "$path.scales", "Expected 1 to 10 positive scales")
                check(locator.threshold in 0.0..1.0, "$path.threshold", "Must be between 0 and 1")
                check(locator.minScoreGap in 0.0..1.0, "$path.min_score_gap", "Must be between 0 and 1")
                locator.roi?.let { region(it, "$path.roi") }
            }
            is Locator.Point -> {
                geometry(locator.sourceGeometry, "$path.source_geometry")
                point(locator.x, locator.y, locator.coordinateSpace, locator.sourceGeometry, path)
                guard(locator.screenGuard, locator.packageName, locator.window, "$path.screen_guard")
            }
        }
    }

    private fun node(node: Locator.Node, path: String, depth: Int) {
        capabilities += "ui.nodes"
        if (depth > 4) {
            check(false, path, "Node relationship depth exceeds 4")
            return
        }
        check(node.resourceId?.isNotBlank() != false, "$path.resource_id", "Must not be blank")
        check(node.className?.isNotBlank() != false, "$path.class_name", "Must not be blank")
        node.text?.let { textMatch(it, "$path.text") }
        node.contentDescription?.let { textMatch(it, "$path.content_description") }
        node.within?.let { region(it, "$path.within") }
        node.ancestor?.let {
            sameWindow(it, node.packageName, node.window, "$path.ancestor")
            node(it, "$path.ancestor", depth + 1)
        }
        node.descendant?.let {
            sameWindow(it, node.packageName, node.window, "$path.descendant")
            node(it, "$path.descendant", depth + 1)
        }
    }

    private fun guard(guard: Locator, packageName: String, window: WindowKind, path: String) {
        sameWindow(guard, packageName, window, path)
        when (guard) {
            is Locator.Point -> {
                check(false, path, "A point cannot identify the current screen")
                return
            }
            is Locator.Node -> check(
                !guard.resourceId.isNullOrBlank() || guard.text != null || guard.contentDescription != null,
                path,
                "Node guard requires a resource ID, text or content description",
            )
            else -> Unit
        }
        locator(guard, path)
    }

    private fun sameWindow(locator: Locator, packageName: String, window: WindowKind, path: String) {
        check(locator.packageName == packageName && locator.window == window, path, "Must use the same package and window")
    }

    private fun gesture(gesture: GestureSpec, path: String) {
        allowedPackage(gesture.packageName, "$path.package_name")
        guard(gesture.screenGuard, gesture.packageName, gesture.window, "$path.screen_guard")
        check(gesture.strokes.size in 1..20, "$path.strokes", "Expected 1 to 20 strokes")
        check(gesture.strokes.sumOf { it.path.size.toLong() } in 1L..1_000L, "$path.strokes", "Expected 1 to 1000 points")
        val first = gesture.strokes.firstOrNull()
        var previousStart = 0L
        gesture.strokes.forEachIndexed { index, stroke ->
            val field = "$path.strokes[$index]"
            range(stroke.startMs, 0L..60_000L, "$field.start_ms")
            range(stroke.durationMs, 1L..60_000L, "$field.duration_ms")
            if (stroke.startMs in 0L..60_000L && stroke.durationMs in 1L..60_000L) {
                check(stroke.startMs + stroke.durationMs <= 60_000, field, "Stroke ends after 60000 ms")
            }
            check(stroke.startMs >= previousStart, "$field.start_ms", "Strokes must be ordered by start time")
            previousStart = stroke.startMs
            check(stroke.sourceGeometry == first?.sourceGeometry, "$field.source_geometry", "All strokes must share the source geometry")
            geometry(stroke.sourceGeometry, "$field.source_geometry")
            check(stroke.path.isNotEmpty(), "$field.path", "At least one point is required")
            stroke.path.forEachIndexed { pointIndex, point ->
                point(point.x, point.y, stroke.coordinateSpace, stroke.sourceGeometry, "$field.path[$pointIndex]")
            }
        }
    }

    private fun point(x: Double, y: Double, space: CoordinateSpace, geometry: SourceGeometry, path: String) {
        when (space) {
            CoordinateSpace.CONTENT_NORMALIZED -> {
                check(x in 0.0..1.0, "$path.x", "Must be between 0 and 1")
                check(y in 0.0..1.0, "$path.y", "Must be between 0 and 1")
            }
            CoordinateSpace.FULL_DISPLAY_PX -> {
                check(x >= 0 && x < geometry.width, "$path.x", "Outside source display")
                check(y >= 0 && y < geometry.height, "$path.y", "Outside source display")
            }
        }
    }

    private fun geometry(geometry: SourceGeometry, path: String) {
        check(geometry.width > 0, "$path.width", "Must be positive")
        check(geometry.height > 0, "$path.height", "Must be positive")
        check(geometry.rotation in setOf(0, 90, 180, 270), "$path.rotation", "Expected 0, 90, 180 or 270 degrees")
        check(geometry.displayId == 0, "$path.display_id", "Only the default display is supported")
    }

    private fun region(region: Region, path: String) {
        check(region.left in 0.0..1.0 && region.right in 0.0..1.0 && region.left < region.right
            && region.top in 0.0..1.0 && region.bottom in 0.0..1.0 && region.top < region.bottom,
            path, "Expected a nonempty region within normalized content bounds")
    }

    private fun textMatch(match: TextMatch, path: String) =
        check(match.value.isNotEmpty(), "$path.value", "Must not be empty")

    private fun allowedPackage(packageName: String, path: String) =
        check(packageName in allowedPackages, path, "Package must be listed in execution.allowed_packages")

    private fun unique(values: List<String>, path: String) =
        check(values.size == values.toSet().size, path, "Duplicate values are not allowed")

    private fun range(value: Long, range: LongRange, path: String) =
        check(value in range, path, "Must be between ${range.first} and ${range.last}")

    private fun check(valid: Boolean, path: String, message: String) {
        if (!valid) errors += ValidationError(path, message)
    }

}
