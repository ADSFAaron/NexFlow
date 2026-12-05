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

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.nexflow.R
import com.nexflow.core.automation.ui.UiBounds
import kotlin.math.abs

/**
 * What "Try it on screen" shows over the app: outlines around what a step would find, and a panel
 * listing each way of finding it with its count and the verdict. Nothing here touches the app —
 * the outline window passes every touch through, so the user can keep navigating to the screen.
 *
 * Plain views for the same reason as [RecordingOverlay]: the accessibility overlay has no
 * lifecycle owner for Compose.
 */
internal class PreviewOverlay private constructor(
    private val service: AccessibilityService,
    private val panel: LinearLayout,
    private val title: TextView,
    private val lines: TextView,
    private val verdict: TextView,
    private val outlines: OutlineView,
) {
    /** One row per way of finding the element: its description and what it found here. */
    data class Line(val label: String, val result: String, val used: Boolean)

    fun show(heading: String, rows: List<Line>, conclusion: String, acted: UiBounds?, others: List<UiBounds>) {
        title.text = heading
        lines.text = rows.withIndex().joinToString("\n") { (index, row) ->
            "${if (row.used) "▶" else " "} ${index + 1}. ${row.label} — ${row.result}"
        }
        lines.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        verdict.text = conclusion
        outlines.update(acted, others)
    }

    fun remove() {
        val windows = service.getSystemService(WindowManager::class.java)
        runCatching { windows.removeView(panel) }
        runCatching { windows.removeView(outlines) }
    }

    /** Full-screen, touch-through layer that outlines the matches in screen coordinates. */
    @SuppressLint("ViewConstructor")
    class OutlineView(context: Context, strokeWidth: Float) : View(context) {
        private val actedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            color = ACTED
        }
        private val otherPaint = Paint(actedPaint).apply { color = OTHER }
        private var acted: UiBounds? = null
        private var others: List<UiBounds> = emptyList()
        private val origin = IntArray(2)

        fun update(acted: UiBounds?, others: List<UiBounds>) {
            this.acted = acted
            this.others = others
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            // Node bounds are in screen coordinates; the window may not start at the screen's corner.
            getLocationOnScreen(origin)
            canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
            others.forEach { canvas.drawRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat(), otherPaint) }
            acted?.let { canvas.drawRect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat(), actedPaint) }
        }
    }

    companion object {
        private const val TAG = "PreviewOverlay"
        private const val SURFACE = 0xF2202124.toInt()
        private const val ON_SURFACE = 0xFFFFFFFF.toInt()
        private const val ON_SURFACE_MUTED = 0xFFC4C7C5.toInt()
        private const val ACTED = 0xFF2ECC71.toInt()
        private const val OTHER = 0xFFF5A623.toInt()

        @SuppressLint("ClickableViewAccessibility")
        fun show(service: AccessibilityService, onDone: () -> Unit): PreviewOverlay? {
            val metrics = service.resources.displayMetrics
            fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), metrics).toInt()
            val windows = service.getSystemService(WindowManager::class.java)

            val outlines = OutlineView(service, dp(3).toFloat())
            val outlineParams = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            }

            val title = TextView(service).apply {
                setTextColor(ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 2
            }
            val lines = TextView(service).apply {
                setTextColor(ON_SURFACE_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 6
            }
            val verdict = TextView(service).apply {
                setTextColor(ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            }
            val done = TextView(service).apply {
                text = service.getString(R.string.preview_done)
                setTextColor(SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minHeight = dp(48)
                setPadding(dp(20), 0, dp(20), 0)
                background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(ON_SURFACE) }
                isClickable = true
                setOnClickListener { onDone() }
            }
            val texts = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(lines, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4) })
                addView(verdict, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })
            }
            val panel = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(SURFACE) }
                elevation = dp(8).toFloat()
                setPadding(dp(16), dp(12), dp(12), dp(12))
                addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(done, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(12) })
            }
            val panelParams = WindowManager.LayoutParams(
                metrics.widthPixels - dp(24),
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                y = dp(32)
            }
            // Dragged up or down like the recording panel, so it never hides the element it outlines.
            val slop = ViewConfiguration.get(service).scaledTouchSlop
            var downY = 0f
            var startY = 0
            panel.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.rawY
                        startY = panelParams.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val moved = downY - event.rawY
                        if (abs(moved) > slop) {
                            panelParams.y = (startY + moved).toInt().coerceIn(0, metrics.heightPixels - view.height)
                            runCatching { windows.updateViewLayout(view, panelParams) }
                        }
                    }
                }
                true
            }

            return runCatching {
                windows.addView(outlines, outlineParams)
                try {
                    windows.addView(panel, panelParams)
                } catch (error: RuntimeException) {
                    runCatching { windows.removeView(outlines) }
                    throw error
                }
                PreviewOverlay(service, panel, title, lines, verdict, outlines)
            }.onFailure { Log.w(TAG, "Preview overlay unavailable", it) }.getOrNull()
        }
    }
}
