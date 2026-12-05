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
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.TemplateCandidate
import com.nexflow.core.automation.ui.resolveTemplateCandidates
import com.nexflow.core.automation.ui.UiBounds
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiImageReader
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.FlowAsset
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.data.FlowAssetStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfDouble
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.roundToInt

@Singleton
class OpenCvUiImageReader @Inject constructor(
    private val frames: VerifiedVisionFrame,
    private val assetStore: FlowAssetStore,
) : UiImageReader {
    private val ready by lazy {
        try {
            OpenCVLoader.initLocal()
        } catch (_: LinkageError) {
            false
        }
    }

    override suspend fun resolve(snapshot: ScreenSnapshot, target: TargetSpec, assets: List<FlowAsset>): UiResult<UiBounds> =
        frames.read(snapshot) { frame ->
            withContext(Dispatchers.Default) {
                if (!ready) return@withContext UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
                for (candidate in listOf(target.primary) + target.alternatives) {
                    ensureActive()
                    val locator = candidate as? Locator.Image
                        ?: return@withContext UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
                    val roi = frame.pixelRegion(snapshot, locator.roi)
                        ?: return@withContext UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
                    val asset = assets.singleOrNull { it.id == locator.assetId }?.let(assetStore::file)
                        ?: return@withContext UiResult.Failed(UiFailure.ASSET_UNAVAILABLE)
                    val matched = find(frame.bitmap, roi, asset, locator, target.occurrence)
                    if (matched !is UiResult.Failed || matched.reason != UiFailure.NOT_FOUND || matched.candidateCount != 0) {
                        return@withContext matched
                    }
                }
                UiResult.Failed(UiFailure.NOT_FOUND, 0)
            }
        }

    private suspend fun find(
        bitmap: Bitmap, roi: UiBounds, asset: File, locator: Locator.Image, occurrence: Int?,
    ): UiResult<UiBounds> {
        val width = roi.right - roi.left
        val height = roi.bottom - roi.top
        if (width.toLong() * height > MAX_PIXELS || locator.scales.size !in 1..10 ||
            locator.threshold !in 0.0..1.0 || locator.minScoreGap !in 0.0..1.0 ||
            locator.scales.any { !it.isFinite() || it <= 0 }
        ) return UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)

        val template = Imgcodecs.imread(asset.absolutePath, Imgcodecs.IMREAD_GRAYSCALE)
        try {
            if (template.cols() !in 8..2_048 || template.rows() !in 8..2_048 || !hasVariance(template)) {
                return UiResult.Failed(UiFailure.ASSET_UNAVAILABLE)
            }
            val crop = Bitmap.createBitmap(bitmap, roi.left, roi.top, width, height)
            val rgba = Mat()
            val gray = Mat()
            try {
                Utils.bitmapToMat(crop, rgba)
                Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
                val matches = mutableListOf<TemplateCandidate>()
                val floor = (locator.threshold - locator.minScoreGap).coerceAtLeast(0.0)
                var fittedScale = false
                for (scale in locator.scales.distinct()) {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val w = (template.cols() * scale).roundToInt()
                    val h = (template.rows() * scale).roundToInt()
                    if (w !in 8..minOf(gray.cols(), 2_048) || h !in 8..minOf(gray.rows(), 2_048)) continue
                    val resized = Mat()
                    val response = Mat()
                    try {
                        Imgproc.resize(template, resized, Size(w.toDouble(), h.toDouble()), 0.0, 0.0,
                            if (scale < 1) Imgproc.INTER_AREA else Imgproc.INTER_LINEAR)
                        if (!hasVariance(resized)) continue
                        fittedScale = true
                        Imgproc.matchTemplate(gray, resized, response, Imgproc.TM_CCOEFF_NORMED)
                        if (!collectPeaks(response, roi, w, h, floor, matches)) {
                            return UiResult.Failed(UiFailure.AMBIGUOUS, matches.size)
                        }
                    } finally {
                        response.release()
                        resized.release()
                    }
                }
                if (!fittedScale) return UiResult.Failed(UiFailure.UNSUPPORTED_LOCATOR)
                return resolveTemplateCandidates(matches, locator.threshold, locator.minScoreGap, occurrence)
            } finally {
                gray.release()
                rgba.release()
                if (crop !== bitmap) crop.recycle()
            }
        } catch (_: org.opencv.core.CvException) {
            return UiResult.Failed(UiFailure.VISION_UNAVAILABLE)
        } finally {
            template.release()
        }
    }

    private fun hasVariance(template: Mat): Boolean {
        val mean = MatOfDouble()
        val deviation = MatOfDouble()
        try {
            Core.meanStdDev(template, mean, deviation)
            return deviation.toArray().firstOrNull()?.let { it.isFinite() && it > 1e-6 } == true
        } finally {
            deviation.release()
            mean.release()
        }
    }

    /** False indicates too many candidate peaks to prove a unique occurrence. */
    private fun collectPeaks(
        response: Mat, roi: UiBounds, width: Int, height: Int, floor: Double, matches: MutableList<TemplateCandidate>,
    ): Boolean {
        repeat(MAX_PEAKS_PER_SCALE) {
            val peak = Core.minMaxLoc(response)
            if (!peak.maxVal.isFinite()) return false
            if (peak.maxVal < floor) return true
            val x = peak.maxLoc.x.toInt()
            val y = peak.maxLoc.y.toInt()
            matches += TemplateCandidate(UiBounds(x + roi.left, y + roi.top, x + roi.left + width, y + roi.top + height), peak.maxVal)

            val left = (x - width / 2).coerceAtLeast(0)
            val top = (y - height / 2).coerceAtLeast(0)
            val right = (x + width / 2 + 1).coerceAtMost(response.cols())
            val bottom = (y + height / 2 + 1).coerceAtMost(response.rows())
            val suppressed = response.submat(Rect(left, top, right - left, bottom - top))
            try {
                suppressed.setTo(Scalar(-2.0)).release()
            } finally {
                suppressed.release()
            }
        }
        return Core.minMaxLoc(response).maxVal < floor
    }

    private companion object {
        const val MAX_PIXELS = 8_000_000L
        const val MAX_PEAKS_PER_SCALE = 24
    }
}
