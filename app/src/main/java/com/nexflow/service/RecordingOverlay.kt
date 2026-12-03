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
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.nexflow.R
import kotlin.math.abs

/**
 * The recording panel floating over the app being recorded: a pulsing dot, the step count, what
 * was captured last, and Stop. Each capture also gives a short haptic tick, so the user can tell
 * a tap was recorded without reading anything.
 *
 * Built from plain views: it lives in the accessibility service's overlay window, which has no
 * lifecycle owner for Compose. Colours are fixed because it sits on top of any app, light or dark.
 * Drag it up or down to uncover what it hides.
 */
internal class RecordingOverlay private constructor(
    private val service: AccessibilityService,
    private val root: LinearLayout,
    private val title: TextView,
    private val detail: TextView,
    private val pulse: ValueAnimator,
) {
    fun recorded(count: Int, what: String) {
        title.text = service.resources.getQuantityString(R.plurals.recording_overlay_title, count, count)
        if (what.isNotEmpty()) detail.text = what
        root.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        root.animate().cancel()
        root.scaleX = 1.06f
        root.scaleY = 1.06f
        root.animate().scaleX(1f).scaleY(1f).setDuration(180).start()
    }

    fun remove() {
        pulse.cancel()
        runCatching { service.getSystemService(WindowManager::class.java).removeView(root) }
    }

    companion object {
        private const val TAG = "RecordingOverlay"
        private const val SURFACE = 0xF2202124.toInt()
        private const val ON_SURFACE = 0xFFFFFFFF.toInt()
        private const val ON_SURFACE_MUTED = 0xFFC4C7C5.toInt()
        private const val RECORD_RED = 0xFFE5484D.toInt()

        @SuppressLint("ClickableViewAccessibility")
        fun show(service: AccessibilityService, idle: String, onStop: () -> Unit): RecordingOverlay? {
            val metrics = service.resources.displayMetrics
            fun dp(value: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), metrics).toInt()

            val dot = View(service).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(RECORD_RED) }
            }
            val title = TextView(service).apply {
                text = service.resources.getQuantityString(R.plurals.recording_overlay_title, 0, 0)
                setTextColor(ON_SURFACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            }
            val detail = TextView(service).apply {
                text = idle
                setTextColor(ON_SURFACE_MUTED)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = dp(200)
            }
            val texts = LinearLayout(service).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(detail)
            }
            // Stop: a white disc with a red square, the familiar stop-recording mark.
            val stopSquare = View(service).apply {
                background = GradientDrawable().apply { cornerRadius = dp(3).toFloat(); setColor(RECORD_RED) }
            }
            val stop = FrameLayout(service).apply {
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(ON_SURFACE) }
                contentDescription = service.getString(R.string.recording_overlay_stop)
                isClickable = true
                setOnClickListener { onStop() }
                addView(stopSquare, FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER))
            }
            val root = LinearLayout(service).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply { cornerRadius = dp(28).toFloat(); setColor(SURFACE) }
                elevation = dp(8).toFloat()
                setPadding(dp(16), dp(10), dp(10), dp(10))
                addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(12) })
                addView(texts, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                // 48dp: the minimum touch target, the one control the user must hit reliably.
                addView(stop, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(12) })
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                // Above the gesture bar; most forms keep their primary button higher than this.
                y = dp(32)
            }

            // Vertical drag, so the panel never has to cover the thing the user needs to tap.
            val windows = service.getSystemService(WindowManager::class.java)
            val slop = ViewConfiguration.get(service).scaledTouchSlop
            var downY = 0f
            var startY = 0
            root.setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downY = event.rawY
                        startY = params.y
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val moved = downY - event.rawY
                        if (abs(moved) > slop) {
                            params.y = (startY + moved).toInt().coerceIn(0, metrics.heightPixels - view.height)
                            runCatching { windows.updateViewLayout(view, params) }
                        }
                    }
                }
                true
            }

            val pulse = ObjectAnimator.ofFloat(dot, View.ALPHA, 1f, 0.3f).apply {
                duration = 700
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
            return runCatching {
                windows.addView(root, params)
                RecordingOverlay(service, root, title, detail, pulse)
            }.onFailure {
                pulse.cancel()
                Log.w(TAG, "Recording overlay unavailable", it)
            }.getOrNull()
        }
    }
}
