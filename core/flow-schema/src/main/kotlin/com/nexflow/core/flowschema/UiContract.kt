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
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonClassDiscriminator

@Serializable
data class TargetSpec(
    val primary: Locator,
    val alternatives: List<Locator> = emptyList(),
    val occurrence: Int? = null,
)

@Serializable
enum class WindowKind { APP, DIALOG, IME, SYSTEM }

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface Locator {
    val packageName: String
    val window: WindowKind

    @Serializable
    @SerialName("NODE")
    data class Node(
        @SerialName("package_name") override val packageName: String,
        override val window: WindowKind = WindowKind.APP,
        @SerialName("resource_id") val resourceId: String? = null,
        val text: TextMatch? = null,
        @SerialName("content_description") val contentDescription: TextMatch? = null,
        @SerialName("class_name") val className: String? = null,
        val visible: Boolean? = null,
        val enabled: Boolean? = null,
        val clickable: Boolean? = null,
        val checked: Boolean? = null,
        val ancestor: Node? = null,
        val descendant: Node? = null,
        val within: Region? = null,
    ) : Locator

    @Serializable
    @SerialName("OCR")
    data class Ocr(
        @SerialName("package_name") override val packageName: String,
        val text: TextMatch,
        val language: OcrLanguage,
        override val window: WindowKind = WindowKind.APP,
        val roi: Region? = null,
        val anchor: Node? = null,
    ) : Locator

    @Serializable
    @SerialName("POINT")
    data class Point(
        @SerialName("package_name") override val packageName: String,
        @SerialName("coordinate_space") val coordinateSpace: CoordinateSpace,
        val x: Double,
        val y: Double,
        @SerialName("source_geometry") val sourceGeometry: SourceGeometry,
        @SerialName("screen_guard") val screenGuard: Locator,
        override val window: WindowKind = WindowKind.APP,
    ) : Locator
}

@Serializable
enum class OcrLanguage {
    @SerialName("zh") ZH,
    @SerialName("latin") LATIN,
}

@Serializable
data class TextMatch(val mode: TextMatchMode, val value: String)

@Serializable
enum class TextMatchMode { EXACT, CONTAINS, STARTS_WITH }

@Serializable
enum class CoordinateSpace { FULL_DISPLAY_PX, CONTENT_NORMALIZED }

@Serializable
data class SourceGeometry(
    val width: Int,
    val height: Int,
    /** Clockwise degrees. */
    val rotation: Int,
    @SerialName("display_id") val displayId: Int = 0,
)

/** Coordinates relative to the guarded window's current content rectangle. */
@Serializable
data class Region(val left: Double, val top: Double, val right: Double, val bottom: Double)

@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
@JsonClassDiscriminator("kind")
sealed interface UiPredicate {
    sealed interface ForTarget : UiPredicate {
        val target: TargetSpec
    }

    @Serializable
    @SerialName("APP_FOREGROUND")
    data class AppForeground(@SerialName("package_name") val packageName: String) : UiPredicate

    @Serializable
    @SerialName("TARGET_PRESENT")
    data class TargetPresent(override val target: TargetSpec) : ForTarget

    @Serializable
    @SerialName("TARGET_ABSENT")
    data class TargetAbsent(override val target: TargetSpec) : ForTarget

    @Serializable
    @SerialName("TARGET_ENABLED")
    data class TargetEnabled(override val target: TargetSpec) : ForTarget

    @Serializable
    @SerialName("TEXT_EQUALS")
    data class TextEquals(override val target: TargetSpec, val value: String) : ForTarget

    @Serializable
    @SerialName("CHECKED_EQUALS")
    data class CheckedEquals(override val target: TargetSpec, val value: Boolean) : ForTarget

    @Serializable
    @SerialName("SCREEN_UNLOCKED")
    data object ScreenUnlocked : UiPredicate

    @Serializable
    @SerialName("REGION_STABLE")
    data class RegionStable(
        @SerialName("package_name") val packageName: String,
        val roi: Region,
        val window: WindowKind = WindowKind.APP,
    ) : UiPredicate
}

/**
 * A step's conditions as one line of text, for a run log: a wait has no config of its own, so its
 * conditions are what say what it was waiting for.
 */
object UiPredicates {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(predicates: List<UiPredicate>): String =
        json.encodeToString(ListSerializer(UiPredicate.serializer()), predicates)

    /** Null for text this version cannot read — a log written by another version, or cut short. */
    fun decode(text: String): List<UiPredicate>? =
        runCatching { json.decodeFromString(ListSerializer(UiPredicate.serializer()), text) }.getOrNull()
}

@Serializable
data class GestureSpec(
    @SerialName("package_name") val packageName: String,
    @SerialName("screen_guard") val screenGuard: Locator,
    val strokes: List<GestureStroke>,
    val window: WindowKind = WindowKind.APP,
)

@Serializable
data class GestureStroke(
    val path: List<GesturePoint>,
    @SerialName("start_ms") val startMs: Long,
    @SerialName("duration_ms") val durationMs: Long,
    @SerialName("coordinate_space") val coordinateSpace: CoordinateSpace,
    @SerialName("source_geometry") val sourceGeometry: SourceGeometry,
)

@Serializable
data class GesturePoint(val x: Double, val y: Double)
