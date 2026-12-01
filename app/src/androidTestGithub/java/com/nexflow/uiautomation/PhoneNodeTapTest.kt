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

import android.Manifest
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.provider.Settings
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.automation.execution.FlowRunScheduler
import com.nexflow.core.automation.execution.ScheduledRun
import com.nexflow.core.automation.ui.NodeSelector
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.TapDispatch
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.service.NexFlowAccessibilityService
import com.nexflow.service.ScreenshotCapture
import com.nexflow.service.ScreenshotCoordinator
import com.nexflow.service.ScreenshotError
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import javax.inject.Inject

@HiltAndroidTest
class PhoneNodeTapTest {
    @get:Rule val hilt = HiltAndroidRule(this)

    @Inject lateinit var driver: AndroidUiNodeDriver
    @Inject lateinit var screenshot: ScreenshotCoordinator

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context get() = instrumentation.targetContext

    @Before
    fun setUp() {
        assumeTrue("Use -PphysicalUiTest to install an isolated copy", context.packageName.endsWith(".uitest"))
        hilt.inject()
    }

    @Test
    fun guardedNodeTapClicksExactlyOnce() = withFixtureActivity { scenario ->
        val packageName = context.packageName
        runBlocking {
            val before = observeFixture(packageName)
            val label = context.getString(R.string.fixture_confirm)
            val ambiguous = TargetSpec(Locator.Node(
                packageName = packageName,
                text = TextMatch(TextMatchMode.EXACT, label),
            ))
            assertEquals(UiResult.Failed(UiFailure.AMBIGUOUS, 2), NodeSelector.resolve(before, ambiguous))
            assertEquals(UiResult.Failed(UiFailure.WRONG_WINDOW), driver.observe("com.nexflow.fixture.other"))
            scenario.onActivity { assertEquals(0, it.clicks) }

            val resourceId = context.resources.getResourceName(R.id.fixture_confirm)
            val selected = before.nodes.single { it.resourceId == resourceId }
            val chosen = TargetSpec(Locator.Node(packageName, resourceId = selected.resourceId, enabled = true))
            scenario.onActivity { it.findViewById<Button>(R.id.fixture_confirm).text = "Updated" }

            val stale = driver.tap(before, chosen)
            assertEquals(UiResult.Failed(UiFailure.STALE_SNAPSHOT), stale)
            scenario.onActivity { assertEquals(0, it.clicks) }

            val config = V2Actions.decode(
                "UI_TAP", Json.encodeToJsonElement(UiTapConfig(chosen)).jsonObject, "/actions/0/config",
            ) as UiTapConfig
            val execution = FlowExecution(allowedPackages = listOf(packageName))
            val outcome = FlowRunScheduler().run(execution, needsScreen = true) {
                val snapshot = observeFixture(packageName)
                driver.tap(snapshot, checkNotNull(config.target), config.allowClickableAncestor)
            }
            assertEquals(ScheduledRun.Finished(UiResult.Available(TapDispatch(1, 0))), outcome)

            instrumentation.waitForIdleSync()
            scenario.onActivity { assertEquals(1, it.clicks) }

            val requestedAt = SystemClock.uptimeMillis()
            var image: Bitmap? = null
            val captured = screenshot.withFrame { frame ->
                image = frame.bitmap
                assertTrue(frame.capturedAtUptimeMs > 0)
                assertTrue(frame.bitmap.width > 0 && frame.bitmap.height > 0)
            }
            assertEquals(ScreenshotCapture.Success(Unit), captured)
            assertTrue(checkNotNull(image).isRecycled)
            if (SystemClock.uptimeMillis() - requestedAt < 900) {
                assertEquals(
                    ScreenshotCapture.Failure(ScreenshotError.RATE_LIMITED),
                    screenshot.withFrame { error("Capture was dispatched inside the cooldown") },
                )
            }
        }
    }

    @Test
    fun pickerAndTrialButtonsReachTheRealService() = withFixtureActivity { scenario ->
        runBlocking { observeFixture(context.packageName) }
        scenario.onActivity { it.findViewById<Button>(R.id.fixture_find_targets).performClick() }
        check(waitForFixture(scenario) { it.findViewById<Spinner>(R.id.fixture_target_picker).adapter?.count == 2 }) {
            "The real screen did not produce both picker choices"
        }

        scenario.onActivity {
            it.findViewById<Spinner>(R.id.fixture_target_picker).setSelection(1)
        }
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES).waitForIdle(300, 3_000)
        scenario.onActivity { it.findViewById<Button>(R.id.fixture_try_tap).performClick() }
        check(waitForFixture(scenario) {
            it.findViewById<TextView>(R.id.fixture_status).text.toString() == context.getString(R.string.fixture_dispatched)
        }) { "The visible trial button did not report a dispatched click" }
        scenario.onActivity { assertEquals(1, it.clicks) }
    }

    private fun waitForFixture(
        scenario: ActivityScenario<UiDriverFixtureActivity>,
        predicate: (UiDriverFixtureActivity) -> Boolean,
    ): Boolean {
        val deadline = SystemClock.uptimeMillis() + 5_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            scenario.onActivity { ready = predicate(it) }
            if (ready) return true
            SystemClock.sleep(50)
        }
        return false
    }

    private fun withFixtureActivity(test: (ActivityScenario<UiDriverFixtureActivity>) -> Unit) = withFixtureAccessibility {
        ActivityScenario.launch<UiDriverFixtureActivity>(
            Intent(context, UiDriverFixtureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ).use(test)
    }

    private suspend fun observeFixture(packageName: String): ScreenSnapshot {
        val deadline = SystemClock.uptimeMillis() + 12_000
        var reason: UiFailure? = null
        while (SystemClock.uptimeMillis() < deadline) {
            when (val result = driver.observe(packageName)) {
                is UiResult.Available -> if (result.value.nodes.any { it.resourceId?.endsWith(":id/fixture_confirm") == true }) {
                    return result.value
                }
                is UiResult.Failed -> reason = result.reason
            }
            delay(50)
        }
        error("No active fixture snapshot. Last driver status: $reason")
    }

    private fun withFixtureAccessibility(test: () -> Unit) {
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        val resolver = context.contentResolver
        val service = ComponentName(context, NexFlowAccessibilityService::class.java).flattenToString()
        val servicesKey = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val enabledKey = Settings.Secure.ACCESSIBILITY_ENABLED
        val originalServices = Settings.Secure.getString(resolver, servicesKey)
        val originallyEnabled = Settings.Secure.getString(resolver, enabledKey)
        val names = originalServices.orEmpty().split(':').filter(String::isNotBlank)
        val addedForTest = names.none { ComponentName.unflattenFromString(it) == ComponentName.unflattenFromString(service) }
        try {
            if (addedForTest) {
                automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_SECURE_SETTINGS)
                try {
                    assertTrue(Settings.Secure.putString(resolver, servicesKey, (names + service).joinToString(":")))
                    assertTrue(Settings.Secure.putInt(resolver, enabledKey, 1))
                } finally {
                    automation.dropShellPermissionIdentity()
                }
            }
            test()
        } finally {
            if (addedForTest) {
                automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_SECURE_SETTINGS)
                try {
                    val current = Settings.Secure.getString(resolver, servicesKey).orEmpty()
                        .split(':').filter(String::isNotBlank)
                        .filterNot { ComponentName.unflattenFromString(it) == ComponentName.unflattenFromString(service) }
                    if (current == names) {
                        Settings.Secure.putString(resolver, servicesKey, originalServices)
                        Settings.Secure.putString(resolver, enabledKey, originallyEnabled)
                    } else {
                        Settings.Secure.putString(resolver, servicesKey, current.joinToString(":"))
                    }
                } finally {
                    automation.dropShellPermissionIdentity()
                }
            }
        }
    }
}
