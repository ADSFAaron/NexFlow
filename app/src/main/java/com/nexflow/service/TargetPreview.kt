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
import android.content.Context
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import androidx.annotation.MainThread
import com.nexflow.R
import com.nexflow.core.automation.ui.NodeSelector
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.locators
import com.nexflow.ui.flows.detail.TargetText
import com.nexflow.uiautomation.AndroidUiNodeDriver
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * "Try it on screen": checks a step's target against the live screen of its app while the user
 * moves around in it, and outlines what a run would act on. Read-only — it never taps, types or
 * scrolls; the same matcher as the run decides, so what is outlined is what would be used.
 */
@Singleton
class TargetPreview @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val driver: AndroidUiNodeDriver,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var connection: AccessibilityService? = null
    private var session: Session? = null
    private var pending: Job? = null

    private class Session(val target: TargetSpec, val allowClickableAncestor: Boolean, val overlay: PreviewOverlay)

    private val mutableAvailable = MutableStateFlow(false)
    /** Whether a preview can start: the service is on and can read screen content. */
    val available = mutableAvailable.asStateFlow()

    @MainThread
    fun connected(service: AccessibilityService) {
        connection = service
        mutableAvailable.value = driver.hasConnection()
    }

    @MainThread
    fun disconnected(service: AccessibilityService) {
        if (connection !== service) return
        stop()
        connection = null
        mutableAvailable.value = false
    }

    /** Opens the target's app with the preview over it. False when the service is off. */
    @MainThread
    fun start(target: TargetSpec, allowClickableAncestor: Boolean): Boolean {
        val service = connection ?: return false
        if (!driver.hasConnection()) return false
        stop()
        val overlay = PreviewOverlay.show(service, onDone = ::finish) ?: return false
        session = Session(target, allowClickableAncestor, overlay)
        overlay.show(heading(target), emptyList(), context.getString(R.string.preview_open_app, appName(target)), null, emptyList())
        context.packageManager.getLaunchIntentForPackage(target.primary.packageName)?.let { launch ->
            runCatching { service.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        schedule()
        return true
    }

    @MainThread
    fun onEvent(service: AccessibilityService, event: AccessibilityEvent) {
        if (session == null || connection !== service) return
        // The panel's own text updates are events too; reacting to them would refresh forever.
        if (event.packageName?.toString() == context.packageName) return
        if (event.eventType and REFRESHING_EVENTS != 0) schedule()
    }

    @MainThread
    fun stop() {
        pending?.cancel()
        pending = null
        session?.overlay?.remove()
        session = null
    }

    /** Coalesces a burst of screen changes into one read, once the screen has had a moment to settle. */
    private fun schedule() {
        if (pending?.isActive == true) return
        pending = scope.launch {
            delay(SETTLE_MS)
            evaluate()
        }
    }

    private suspend fun evaluate() {
        val current = session ?: return
        val target = current.target
        val snapshot = driver.observe(target.primary.packageName)
        if (session !== current) return
        if (snapshot !is UiResult.Available) {
            val reason = (snapshot as UiResult.Failed).reason
            // Mid-transition: the next screen event brings another read.
            if (reason == UiFailure.STALE_SNAPSHOT || reason == UiFailure.SNAPSHOT_INCOMPLETE) return
            val message = if (reason == UiFailure.WRONG_WINDOW) {
                context.getString(R.string.preview_open_app, appName(target))
            } else {
                context.getString(R.string.preview_unsupported) + " (${reason.name})"
            }
            current.overlay.show(heading(target), emptyList(), message, null, emptyList())
            return
        }
        val probe = NodeSelector.probe(snapshot.value, target, current.allowClickableAncestor)
        val used = probe.locators.indexOfFirst { !it.matches.isNullOrEmpty() }
        val rows = target.locators.zip(probe.locators).mapIndexed { index, (locator, hits) ->
            val matches = hits.matches
            PreviewOverlay.Line(
                TargetText.locator(context, locator),
                when {
                    matches == null -> context.getString(R.string.preview_unsupported)
                    matches.isEmpty() -> context.getString(R.string.preview_none)
                    else -> context.resources.getQuantityString(R.plurals.preview_count, matches.size, matches.size)
                },
                used = index == used,
            )
        }
        val result = probe.result
        val conclusion = context.getString(
            when {
                result is UiResult.Available && probe.acted != null -> R.string.preview_verdict_ok
                result is UiResult.Failed && result.reason == UiFailure.AMBIGUOUS -> R.string.preview_verdict_ambiguous
                else -> R.string.preview_verdict_none
            },
        )
        // The deciding locator's other hits, so an ambiguous match shows what it could not choose between.
        val others = probe.locators.getOrNull(used)?.matches.orEmpty()
            .filter { it.path != probe.acted?.path }.map { it.bounds }
        current.overlay.show(heading(target), rows, conclusion, probe.acted?.bounds, others)
    }

    /** Back to NexFlow, where the step being edited is still open. */
    private fun finish() {
        stop()
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            runCatching {
                (connection ?: context).startActivity(
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                )
            }
        }
    }

    private fun heading(target: TargetSpec) =
        context.getString(R.string.preview_overlay_title, TargetText.locator(context, target.primary))

    private fun appName(target: TargetSpec): String = runCatching {
        val pm = context.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(target.primary.packageName, 0)).toString()
    }.getOrDefault(target.primary.packageName)

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Access {
        fun targetPreview(): TargetPreview
    }

    companion object {
        private const val SETTLE_MS = 300L
        private const val REFRESHING_EVENTS = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or AccessibilityEvent.TYPE_VIEW_SCROLLED or
            AccessibilityEvent.TYPE_WINDOWS_CHANGED

        fun from(context: Context): TargetPreview =
            EntryPointAccessors.fromApplication(context.applicationContext, Access::class.java).targetPreview()
    }
}
