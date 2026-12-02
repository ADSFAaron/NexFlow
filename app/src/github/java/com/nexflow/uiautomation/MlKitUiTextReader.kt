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
package com.nexflow.uiautomation

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import androidx.core.graphics.createBitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.nexflow.core.automation.ui.NodeSelector
import com.nexflow.core.automation.ui.RecognizedUiText
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.UiBounds
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.automation.ui.UiTextReader
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.OcrLanguage
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.service.ScreenshotFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.concurrent.Executor
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/** Scoped screenshot with bundled recognizers. Only completed, verified reads leave this class. */
@Singleton
class MlKitUiTextReader @Inject constructor(
    private val frames: VerifiedVisionFrame,
) : UiTextReader {
    private val latin by lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
    private val chinese by lazy { TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build()) }
    private val recognition = Mutex()

    override suspend fun resolve(snapshot: ScreenSnapshot, target: TargetSpec): UiResult<RecognizedUiText> =
        frames.read(snapshot) { frame -> findText(frame, snapshot, target) }

    private suspend fun findText(
        frame: ScreenshotFrame,
        snapshot: ScreenSnapshot,
        target: TargetSpec,
    ): UiResult<RecognizedUiText> {
        val recognized = mutableMapOf<Pair<OcrLanguage, UiBounds>, Text>()
        for (candidate in listOf(target.primary) + target.alternatives) {
            val locator = candidate as? Locator.Ocr ?: return UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
            val anchor = locator.anchor
            if (anchor != null && NodeSelector.resolve(snapshot, TargetSpec(anchor)) !is UiResult.Available) {
                return UiResult.Failed(UiFailure.PRECONDITION_FAILED)
            }
            val roi = frame.pixelRegion(snapshot, locator.roi) ?: return UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
            val key = locator.language to roi
            val text = recognized[key] ?: when (val capture = recognize(frame.bitmap, roi, locator.language)) {
                is UiResult.Available -> capture.value.also { recognized[key] = it }
                is UiResult.Failed -> return capture
            }
            val matches = matches(text, locator.text, roi)
            if (matches.isEmpty()) continue
            val index = target.occurrence
            if (index == null && matches.size != 1) return UiResult.Failed(UiFailure.AMBIGUOUS, matches.size)
            val hit = matches.getOrNull(index ?: 0) ?: return UiResult.Failed(UiFailure.NOT_FOUND, matches.size)
            return UiResult.Available(hit)
        }
        return UiResult.Failed(UiFailure.NOT_FOUND, 0)
    }

    private suspend fun recognize(bitmap: Bitmap, roi: UiBounds, language: OcrLanguage): UiResult<Text> =
        withContext(Dispatchers.Default) {
            val width = roi.right - roi.left
            val height = roi.bottom - roi.top
            if (width.toLong() * height > MAX_PIXELS) return@withContext UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
            if (!recognition.tryLock()) return@withContext UiResult.Failed(UiFailure.RATE_LIMITED)
            val input = try {
                createBitmap(width, height)
            } catch (_: IllegalArgumentException) {
                recognition.unlock()
                return@withContext UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
            }
            try {
                Canvas(input).drawBitmap(bitmap, Rect(roi.left, roi.top, roi.right, roi.bottom), Rect(0, 0, width, height), null)
            } catch (_: RuntimeException) {
                input.recycle()
                recognition.unlock()
                return@withContext UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
            }
            suspendCancellableCoroutine<UiResult<Text>> { continuation ->
                fun release() {
                    input.recycle()
                    recognition.unlock()
                }
                if (!continuation.isActive) {
                    release()
                    return@suspendCancellableCoroutine
                }
                try {
                    val recognizer = if (language == OcrLanguage.ZH) chinese else latin
                    recognizer.process(InputImage.fromBitmap(input, 0)).addOnCompleteListener(DIRECT) { task ->
                        val result = if (task.isSuccessful) UiResult.Available(task.result)
                        else UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
                        release()
                        continuation.resume(result)
                    }
                } catch (_: RuntimeException) {
                    release()
                    continuation.resume(UiResult.Failed(UiFailure.VISION_UNAVAILABLE))
                }
            }
        }

    private fun matches(result: Text, expected: TextMatch, roi: UiBounds): List<RecognizedUiText> =
        result.textBlocks.flatMap { block ->
            block.lines.flatMap { line ->
                val words = line.elements.mapNotNull { element -> match(element.text, element.boundingBox, expected, roi) }
                if (words.isNotEmpty()) words else listOfNotNull(match(line.text, line.boundingBox, expected, roi))
            }
        }.distinct().sortedWith(compareBy({ it.bounds.top }, { it.bounds.left }))

    private fun match(text: String, bounds: Rect?, expected: TextMatch, roi: UiBounds): RecognizedUiText? {
        if (bounds == null || bounds.isEmpty) return null
        val observed = Normalizer.normalize(text, Normalizer.Form.NFC)
        val wanted = Normalizer.normalize(expected.value, Normalizer.Form.NFC)
        val matches = when (expected.mode) {
            TextMatchMode.EXACT -> observed == wanted
            TextMatchMode.CONTAINS -> observed.contains(wanted)
            TextMatchMode.STARTS_WITH -> observed.startsWith(wanted)
        }
        if (!matches) return null
        return RecognizedUiText(observed,
            UiBounds(bounds.left + roi.left, bounds.top + roi.top, bounds.right + roi.left, bounds.bottom + roi.top))
    }

    private companion object {
        const val MAX_PIXELS = 8_000_000L
        val DIRECT = Executor { it.run() }
    }
}
