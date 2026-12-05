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
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.provider.Settings
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.nexflow.R
import com.nexflow.core.automation.execution.FlowRunScheduler
import com.nexflow.core.automation.execution.RunContext
import com.nexflow.core.automation.execution.RunDebugOptions
import com.nexflow.core.automation.execution.RunPosition
import com.nexflow.core.automation.execution.RunPhase
import com.nexflow.core.automation.execution.ScheduledRun
import com.nexflow.core.automation.LogText
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.interpreter.InterpreterResult
import com.nexflow.core.automation.interpreter.StepReport
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Variable
import com.nexflow.core.automation.model.VariableType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.core.automation.ui.NodeMutationExecutor
import com.nexflow.core.automation.ui.NodeSelector
import com.nexflow.core.automation.ui.ScreenSnapshot
import com.nexflow.core.automation.ui.TapDispatch
import com.nexflow.core.automation.ui.UiFailure
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.automation.ui.UiTapExecutor
import com.nexflow.core.automation.ui.UiGestureExecutor
import com.nexflow.core.automation.ui.UiControlExecutor
import com.nexflow.core.flowschema.ActionPolicy
import com.nexflow.core.flowschema.BindingStatus
import com.nexflow.core.flowschema.CoordinateSpace
import com.nexflow.core.flowschema.GesturePoint
import com.nexflow.core.flowschema.GestureSpec
import com.nexflow.core.flowschema.GestureStroke
import com.nexflow.core.flowschema.GlobalAction
import com.nexflow.core.flowschema.SourceGeometry
import com.nexflow.core.flowschema.UiGestureConfig
import com.nexflow.core.flowschema.UiGlobalActionConfig
import com.nexflow.core.flowschema.UiLongPressConfig
import com.nexflow.core.flowschema.OcrLanguage
import com.nexflow.core.flowschema.QueryProperty
import com.nexflow.core.flowschema.Region
import com.nexflow.core.flowschema.QuerySource
import com.nexflow.core.flowschema.ScrollDirection
import com.nexflow.core.flowschema.TextOperation
import com.nexflow.core.flowschema.TextTransformConfig
import com.nexflow.core.flowschema.UiAssertConfig
import com.nexflow.core.flowschema.UiQueryConfig
import com.nexflow.core.flowschema.UiScrollToConfig
import com.nexflow.core.flowschema.UiSetCheckedConfig
import com.nexflow.core.flowschema.UiSetTextConfig
import com.nexflow.core.flowschema.UiTapConfig
import com.nexflow.core.flowschema.UiWaitConfig
import com.nexflow.core.flowschema.UiWaitForUserConfig
import com.nexflow.core.flowschema.FlowAsset
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.FlowRequirements
import com.nexflow.core.flowschema.FlowSerializer
import com.nexflow.core.flowschema.FlowSource
import com.nexflow.core.flowschema.ImportWarnings
import com.nexflow.core.flowschema.NexArchive
import com.nexflow.core.flowschema.NexArchiveKind
import com.nexflow.core.flowschema.NexArchiveSource
import com.nexflow.core.flowschema.VariableJson
import com.nexflow.data.FlowAssetStore
import com.nexflow.data.local.NexFlowDatabase
import com.nexflow.data.repository.FlowRepositoryImpl
import com.nexflow.data.repository.GlobalVariableRepositoryImpl
import com.nexflow.data.toDomain
import com.nexflow.data.toFlowJson
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.core.flowschema.TextMatch
import com.nexflow.core.flowschema.TextMatchMode
import com.nexflow.core.flowschema.UiPredicate
import com.nexflow.core.flowschema.V2Actions
import com.nexflow.nfc.NfcBackgroundDispatch
import com.nexflow.permissions.FlowPermissionChecker
import com.nexflow.prefs.ExecutionFeedbackPrefs
import com.nexflow.service.FlowEngine
import com.nexflow.service.NexFlowAccessibilityService
import com.nexflow.service.ScreenshotCapture
import com.nexflow.service.ScreenshotCoordinator
import com.nexflow.shortcut.ShortcutSyncManager
import com.nexflow.trigger.TimeTriggerScheduler
import com.nexflow.ui.flowimport.ImportReviewHost
import com.nexflow.ui.flowimport.ImportViewModel
import com.nexflow.ui.flows.detail.FlowDetailScreen
import com.nexflow.ui.flows.detail.FlowDetailViewModel
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.UUID
import javax.inject.Inject

@HiltAndroidTest
class PhoneNodeTapTest {
    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createEmptyComposeRule()

    @Inject lateinit var permissionChecker: FlowPermissionChecker
    @Inject lateinit var shortcutSyncManager: ShortcutSyncManager

    @Inject lateinit var driver: AndroidUiNodeDriver
    @Inject lateinit var screenshot: ScreenshotCoordinator
    @Inject lateinit var executors: Set<@JvmSuppressWildcards ActionExecutor>
    @Inject lateinit var timeScheduler: TimeTriggerScheduler
    @Inject lateinit var nfcDispatch: NfcBackgroundDispatch
    @Inject lateinit var engine: FlowEngine
    @Inject lateinit var flows: FlowRepository
    @Inject lateinit var globalVariables: GlobalVariableRepository
    @Inject lateinit var assets: FlowAssetStore
    @Inject lateinit var imageReader: OpenCvUiImageReader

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
                val display = checkNotNull(before.identity.displayBounds)
                assertEquals(before.identity.displayId, frame.geometry.displayId)
                assertEquals(before.identity.rotation, frame.geometry.rotation)
                assertEquals(display.right - display.left, frame.geometry.width)
                assertEquals(display.bottom - display.top, frame.geometry.height)
            }
            assertEquals(ScreenshotCapture.Success(Unit), captured)
            assertTrue(checkNotNull(image).isRecycled)
            // A second capture inside the platform interval waits for it instead of failing.
            assertEquals(ScreenshotCapture.Success(Unit), screenshot.withFrame { })
            assertTrue(SystemClock.uptimeMillis() - requestedAt >= 1_000)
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

    @Test
    fun v2DraftBindsToARealNodeAndRoundTripsThroughRoom() = withFixtureActivity { scenario ->
        runBlocking {
            val packageName = context.packageName
            val fixture = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", packageName)
            val price = Json.parseToJsonElement("9007199254740993.0100")
            val decoded = FlowSerializer.decodeForVersion(fixture, 2).getOrThrow()
            val counter = TargetSpec(Locator.Node(packageName, resourceId = context.resources.getResourceName(R.id.fixture_count)))
            val pending = decoded.actions.single()
            val policy = checkNotNull(pending.policy)
            val file = decoded.copy(
                enabled = true,
                actions = listOf(pending.copy(policy = policy.copy(
                    preconditions = policy.preconditions + UiPredicate.TextEquals(counter, context.getString(R.string.fixture_count, 0)),
                    postconditions = listOf(UiPredicate.TextEquals(counter, context.getString(R.string.fixture_count, 1))),
                ))),
                source = FlowSource(demonstrationId = "phone-fixture"),
                variables = listOf(VariableJson("price", "DECIMAL", price)),
            )
            val action = file.actions.single()

            val db = Room.inMemoryDatabaseBuilder(context, NexFlowDatabase::class.java).build()
            try {
                val repo = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao())
                val currentRepo = FlowRepositoryImpl(db, db.flowDao(), db.executionLogDao(), db.executionStepDao(), formatVersion = 1)
                val globals = GlobalVariableRepositoryImpl(db.globalVariableDao())
                val importer = ImportViewModel(repo, globals)
                val engine = FlowEngine(
                    repository = repo,
                    globalVariableRepository = globals,
                    triggerHandlerSet = emptySet(),
                    actionExecutorSet = executors,
                    conditionEvaluatorSet = emptySet(),
                    timeTriggerScheduler = timeScheduler,
                    nfcBackgroundDispatch = nfcDispatch,
                    context = context,
                )
                importer.importAuto(FlowSerializer.encode(file))
                val result = withTimeout(10_000) { importer.result.filterNotNull().first() }
                assertEquals("$result", 1, result.imported)
                assertEquals(action.id, result.warnings.single { it.code == ImportWarnings.NEEDS_BINDING }.itemId)

                val draft = checkNotNull(repo.getById(file.id))
                assertNull(currentRepo.getById(file.id))
                assertFalse(draft.enabled)
                assertEquals(BindingStatus.NEEDS_BINDING, draft.actions.single().origin?.bindingStatus)
                val toastEnabled = ExecutionFeedbackPrefs.isToastEnabled(context)
                ExecutionFeedbackPrefs.setToastEnabled(context, false)
                try {
                    assertEquals(ExecutionStatus.FAIL, engine.runNow(file.id))
                } finally {
                    ExecutionFeedbackPrefs.setToastEnabled(context, toastEnabled)
                }
                val blocked = repo.observeLogsForFlow(file.id).first().single()
                assertEquals(LogText.of("target_needs_binding", action.id), blocked.errorMessage)
                assertEquals(action.id, repo.observeStepsForLog(blocked.id).first().single().actionId)
                scenario.onActivity { assertEquals(0, it.clicks) }

                val resourceId = context.resources.getResourceName(R.id.fixture_confirm)
                val node = observeFixture(packageName).nodes.single { it.resourceId == resourceId }
                val target = TargetSpec(Locator.Node(packageName, resourceId = node.resourceId))
                calibrateWithEditor(scenario, importer, resourceId) { flowId, actionId ->
                    assertEquals(file.id, flowId)
                    assertEquals(action.id, actionId)
                    FlowDetailViewModel(
                        SavedStateHandle(mapOf("flowId" to flowId, "focus" to actionId)),
                        repo, globals, engine, permissionChecker, shortcutSyncManager,
                    )
                }
                observeFixture(packageName)

                val reloaded = checkNotNull(repo.getById(file.id))
                val exported = FlowSerializer.decodeForVersion(FlowSerializer.encode(reloaded.toFlowJson()), 2).getOrThrow()
                val calibrated = exported.actions.single()
                assertFalse(exported.enabled)
                assertEquals(action.id, calibrated.id)
                assertEquals(action.policy, calibrated.policy)
                assertEquals(BindingStatus.VERIFIED, calibrated.origin?.bindingStatus)
                val config = V2Actions.decode(calibrated.type, calibrated.config, "/actions/0/config") as UiTapConfig
                assertEquals(target, config.target)
                assertEquals(file.execution, exported.execution)
                assertEquals(file.requirements, exported.requirements)
                assertEquals(file.source, exported.source)
                assertEquals(file.assets, exported.assets)
                assertEquals(price, exported.variables.single().defaultValue)

                ExecutionFeedbackPrefs.setToastEnabled(context, false)
                try {
                    val status = engine.runNow(file.id)
                    val firstRun = repo.observeLogsForFlow(file.id).first().firstOrNull { it.id != blocked.id }
                    assertEquals(firstRun?.errorMessage, ExecutionStatus.SUCCESS, status)
                    scenario.onActivity { assertEquals(1, it.clicks) }
                    val run = repo.observeLogsForFlow(file.id).first().single { it.status == ExecutionStatus.SUCCESS }
                    val step = repo.observeStepsForLog(run.id).first().single()
                    assertEquals(action.id, step.actionId)
                    assertEquals(UiTapExecutor.NOTE_VERIFIED, step.note)

                    // Repeating the same flow would now violate the declared counter guard.
                    assertEquals(ExecutionStatus.FAIL, engine.runNow(file.id))
                    scenario.onActivity { assertEquals(1, it.clicks) }
                    val failure = repo.observeLogsForFlow(file.id).first()
                        .single { it.status == ExecutionStatus.FAIL && it.id != blocked.id }
                    assertEquals(LogText.of("ui_tap_failed", UiFailure.PRECONDITION_FAILED), failure.errorMessage)
                } finally {
                    ExecutionFeedbackPrefs.setToastEnabled(context, toastEnabled)
                }
            } finally {
                db.close()
            }
        }
    }

    @Test
    fun nodeReadsAndEnsuredStateUseTheRealAndroidNode() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            observeFixture(app)
            fun locator(id: Int) = TargetSpec(Locator.Node(app, resourceId = context.resources.getResourceName(id)))
            val field = locator(R.id.fixture_text)
            val checkbox = locator(R.id.fixture_checked)
            val fixture = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)

            val settle = ActionPolicy(timeoutMs = 8_000, stableMs = 100)
            val actions = mutableListOf<Action>()
            fun step(type: ActionType, config: kotlinx.serialization.json.JsonElement, policy: ActionPolicy? = null) {
                actions += Action("fixture-${actions.size}", type, config.jsonObject, actions.size, true, policy)
            }
            step(ActionType.UI_ASSERT, Json.encodeToJsonElement(UiAssertConfig),
                settle.copy(stableMs = 0, preconditions = listOf(UiPredicate.TargetPresent(field))))
            step(ActionType.UI_WAIT, Json.encodeToJsonElement(UiWaitConfig()),
                settle.copy(preconditions = listOf(UiPredicate.TargetPresent(checkbox))))
            step(ActionType.TEXT_TRANSFORM, Json.encodeToJsonElement(TextTransformConfig("  NexFlow  ",
                TextOperation.TRIM, "value")))
            step(ActionType.UI_SET_TEXT, Json.encodeToJsonElement(UiSetTextConfig("{{value}}", field)), settle)
            step(ActionType.UI_SET_CHECKED, Json.encodeToJsonElement(UiSetCheckedConfig(true, checkbox)), settle)
            step(ActionType.UI_QUERY, Json.encodeToJsonElement(UiQueryConfig(
                QueryProperty.CHECKED, QuerySource.NODE, "checked", target = checkbox,
            )))
            step(ActionType.UI_ASSERT, Json.encodeToJsonElement(UiAssertConfig),
                settle.copy(stableMs = 0, preconditions = listOf(
                    UiPredicate.CheckedEquals(checkbox, true), UiPredicate.TextEquals(field, "NexFlow"),
                )))
            val flow = FlowSerializer.decodeForVersion(fixture, 2).getOrThrow().toDomain().copy(
                actions = actions,
                variables = listOf(Variable("value", VariableType.STRING, ""), Variable("checked", VariableType.BOOLEAN, "false")),
            )
            val interpreter = FlowInterpreter(executors.associateBy { it.supportedType })
            val steps = mutableListOf<StepReport>()
            assertEquals(InterpreterResult.Success, interpreter.execute(flow, onStep = { steps += it }))
            assertEquals(2, steps.count { it.note == NodeMutationExecutor.NOTE_NODE_STATE_VERIFIED })
            scenario.onActivity {
                assertEquals("NexFlow", it.findViewById<EditText>(R.id.fixture_text).text.toString())
                assertTrue(it.findViewById<CheckBox>(R.id.fixture_checked).isChecked)
                assertEquals(1, it.checkedChanges)
            }
            steps.clear()
            assertEquals(InterpreterResult.Success, interpreter.execute(flow, onStep = { steps += it }))
            assertEquals(2, steps.count { it.status == ExecutionStatus.SKIPPED &&
                it.note == NodeMutationExecutor.NOTE_STATE_ALREADY_SET })
            scenario.onActivity { assertEquals(1, it.checkedChanges) }

            val clear = actions.single { it.type == ActionType.UI_SET_TEXT }.copy(
                configJson = Json.encodeToJsonElement(UiSetTextConfig("", field)).jsonObject,
            )
            assertEquals(InterpreterResult.Success, interpreter.execute(flow.copy(actions = listOf(clear))))
            scenario.onActivity { assertEquals("", it.findViewById<EditText>(R.id.fixture_text).text.toString()) }
        }
    }

    @Test
    fun scrollsOnlyTheRequestedContainerUntilItsTargetIsVisible() = withFixtureActivity { scenario ->
        val app = context.packageName
        val containerId = context.resources.getResourceName(R.id.fixture_scroll)
        val targetId = context.resources.getResourceName(R.id.fixture_duplicate)
        scenario.onActivity { activity ->
            val column = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            column.addView(TextView(activity).apply { id = R.id.fixture_duplicate; text = "Outside target" })
            val rows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            repeat(8) { index ->
                rows.addView(TextView(activity).apply {
                    text = "Row $index"
                    if (index == 7) id = R.id.fixture_duplicate
                }, LinearLayout.LayoutParams(-1, 460))
            }
            column.addView(ScrollView(activity).apply {
                id = R.id.fixture_scroll
                addView(rows)
            }, LinearLayout.LayoutParams(-1, 0, 1f))
            activity.setContentView(column)
        }
        runBlocking {
            withTimeout(6_000) {
                while (true) {
                    val observed = driver.observe(app)
                    if (observed is UiResult.Available && observed.value.nodes.any { it.resourceId == containerId }) break
                    delay(100)
                }
            }
            val document = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val config = UiScrollToConfig(ScrollDirection.DOWN,
                TargetSpec(Locator.Node(app, resourceId = targetId)),
                TargetSpec(Locator.Node(app, resourceId = containerId)), maxScrolls = 10)
            val scroll = Action("scroll", ActionType.UI_SCROLL_TO,
                Json.encodeToJsonElement(config).jsonObject, 0, true)
            val flow = FlowSerializer.decodeForVersion(document, 2).getOrThrow().toDomain().copy(actions = listOf(scroll))
            val result = FlowInterpreter(executors.associateBy { it.supportedType }).execute(flow)
            assertEquals(InterpreterResult.Success, result)
            scenario.onActivity { assertTrue(it.findViewById<ScrollView>(R.id.fixture_scroll).scrollY > 0) }
        }
    }

    @Test
    fun longPressAndTwoStrokesUseTheGuardedPlatformQueue() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            val fixture = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(fixture, 2).getOrThrow().toDomain()
            fun node(id: Int) = Locator.Node(app, resourceId = context.resources.getResourceName(id))
            val interpreter = FlowInterpreter(executors.associateBy { it.supportedType })
            val reports = mutableListOf<StepReport>()
            val holdDuration = ViewConfiguration.getLongPressTimeout().toLong().coerceIn(500, 9_000) + 120
            val hold = Action("hold", ActionType.UI_LONG_PRESS,
                Json.encodeToJsonElement(UiLongPressConfig(TargetSpec(node(R.id.fixture_confirm)), holdDuration)).jsonObject,
                0, true)
            observeFixture(app)
            assertEquals(InterpreterResult.Success, interpreter.execute(base.copy(actions = listOf(hold)), onStep = { reports += it }))
            assertEquals(UiGestureExecutor.NOTE_GESTURE_DISPATCHED, reports.single().note)
            scenario.onActivity {
                assertEquals(1, it.longPresses)
                assertEquals(0, it.clicks)
            }

            val screen = observeFixture(app)
            val display = checkNotNull(screen.identity.displayBounds)
            val source = SourceGeometry(display.right - display.left, display.bottom - display.top, screen.identity.rotation)
            fun stroke(id: Int, start: Long): GestureStroke {
                val observed = screen.nodes.single { it.resourceId == node(id).resourceId }
                val rect = observed.bounds
                val point = GesturePoint((rect.left + rect.right) / 2.0, (rect.top + rect.bottom) / 2.0)
                return GestureStroke(listOf(point), start, 60, CoordinateSpace.FULL_DISPLAY_PX, source)
            }
            val config = UiGestureConfig(GestureSpec(app, node(R.id.fixture_confirm),
                listOf(stroke(R.id.fixture_confirm, 0), stroke(R.id.fixture_duplicate, 200))))
            val gesture = Action("two-strokes", ActionType.UI_GESTURE, Json.encodeToJsonElement(config).jsonObject, 0, true)
            assertEquals(InterpreterResult.Success, interpreter.execute(base.copy(actions = listOf(gesture))))
            scenario.onActivity {
                assertEquals(1, it.longPresses)
                assertEquals(2, it.clicks)
            }

            observeFixture(app)
            val position = stroke(R.id.fixture_confirm, 0).path.single()
            val point = Locator.Point(app, CoordinateSpace.FULL_DISPLAY_PX, position.x, position.y,
                source, node(R.id.fixture_confirm))
            val tap = Action("point", ActionType.UI_TAP,
                Json.encodeToJsonElement(UiTapConfig(TargetSpec(point))).jsonObject, 0, true)
            assertEquals(InterpreterResult.Success, interpreter.execute(base.copy(actions = listOf(tap))))
            scenario.onActivity { assertEquals(3, it.clicks) }
        }
    }

    @Test
    fun waitingForUserChecksTheLiveFixtureBeforeSendingBackOnce() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            val button = TargetSpec(Locator.Node(app, resourceId = context.resources.getResourceName(R.id.fixture_confirm)))
            val checkpoint = Action("checkpoint", ActionType.UI_WAIT_FOR_USER,
                Json.encodeToJsonElement(UiWaitForUserConfig("Update fixture label")).jsonObject, 0, true,
                ActionPolicy(resumePreconditions = listOf(UiPredicate.TextEquals(button, "Ready"))))
            val back = Action("back", ActionType.UI_GLOBAL_ACTION,
                Json.encodeToJsonElement(UiGlobalActionConfig(GlobalAction.BACK)).jsonObject, 1, true,
                ActionPolicy(
                    preconditions = listOf(UiPredicate.TextEquals(button, "Ready")),
                    postconditions = listOf(UiPredicate.TextEquals(button, "Back received")),
                    stableMs = 0,
                ))
            var backCount = 0
            scenario.onActivity { activity ->
                activity.onBackPressedDispatcher.addCallback(activity, object : OnBackPressedCallback(true) {
                    override fun handleOnBackPressed() {
                        backCount++
                        activity.findViewById<Button>(R.id.fixture_confirm).text = "Back received"
                    }
                })
            }
            val flow = base.copy(actions = listOf(checkpoint, back))
            val reports = mutableListOf<StepReport>()
            val scheduler = FlowRunScheduler()
            val run = RunContext(flow)
            val control = checkNotNull(run.control)
            val execution = checkNotNull(flow.metadata).execution
            observeFixture(app)

            val result = async {
                scheduler.run(execution, needsScreen = true, control = control) {
                    FlowInterpreter(executors.associateBy { it.supportedType })
                        .execute(flow, onStep = { reports += it }, run = run)
                }
            }
            val waiting = withTimeout(5_000) { control.state.first { it.phase == RunPhase.WAITING_USER } }
            assertEquals("Update fixture label", waiting.reason)
            assertEquals(ScheduledRun.Finished(Unit), scheduler.run(execution, needsScreen = true) {})
            scenario.onActivity { it.findViewById<Button>(R.id.fixture_confirm).text = "Ready" }
            withTimeout(5_000) {
                while (observeFixture(app).nodes.none { it.resourceId?.endsWith(":id/fixture_confirm") == true && it.text == "Ready" }) {
                    delay(50)
                }
            }
            assertTrue(control.resume())
            assertEquals(ScheduledRun.Finished(InterpreterResult.Success), withTimeout(12_000) { result.await() })
            assertEquals(UiControlExecutor.NOTE_GLOBAL_VERIFIED, reports.last().note)
            scenario.onActivity {
                assertEquals(1, backCount)
                assertEquals(0, it.clicks)
            }
        }
    }

    @Test
    fun foregroundServiceOwnsTheRunAcrossDebugStops() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            val button = TargetSpec(Locator.Node(app, resourceId = context.resources.getResourceName(R.id.fixture_confirm)))
            val counter = TargetSpec(Locator.Node(app, resourceId = context.resources.getResourceName(R.id.fixture_count)))
            fun tap(index: Int) = Action(
                "tap-$index", ActionType.UI_TAP, Json.encodeToJsonElement(UiTapConfig(button)).jsonObject, index, true,
                ActionPolicy(
                    preconditions = listOf(UiPredicate.TextEquals(counter, context.getString(R.string.fixture_count, index))),
                    postconditions = listOf(UiPredicate.TextEquals(counter, context.getString(R.string.fixture_count, index + 1))),
                    stableMs = 0,
                ),
            )
            val flow = base.copy(id = UUID.randomUUID().toString(), actions = listOf(tap(0), tap(1), tap(2)), enabled = false)
            assertTrue(flows.insertIfAbsent(flow))
            try {
                observeFixture(app)
                assertTrue(engine.requestUserRun(flow.id, RunDebugOptions(pauseBeforeFirstStep = true)))
                val running = withTimeout(8_000) {
                    engine.runningFlows.first { runs -> runs.any { it.id == flow.id } }.single { it.id == flow.id }
                }
                val control = checkNotNull(running.control)
                val firstStop = withTimeout(8_000) { control.first { it.phase == RunPhase.PAUSED } }
                assertEquals(RunPosition("tap-0", 0), firstStop.position)
                scenario.onActivity { assertEquals(0, it.clicks) }

                assertTrue(engine.stepRun(running.runId))
                withTimeout(8_000) { control.first { it.phase == RunPhase.PAUSED && it.position?.actionId == "tap-1" } }
                scenario.onActivity { assertEquals(1, it.clicks) }

                assertTrue(engine.runToAction(running.runId, "tap-2"))
                withTimeout(8_000) { control.first { it.phase == RunPhase.PAUSED && it.position?.actionId == "tap-2" } }
                scenario.onActivity { assertEquals(2, it.clicks) }

                assertTrue(engine.resumeRun(running.runId))
                val log = withTimeout(8_000) { flows.observeLog(running.runId).filterNotNull().first() }
                assertEquals(ExecutionStatus.SUCCESS, log.status)
                scenario.onActivity { assertEquals(3, it.clicks) }
            } finally {
                engine.runningFlows.value.firstOrNull { it.id == flow.id }?.let { active ->
                    engine.cancelRun(active.runId)
                    withTimeout(8_000) { engine.runningFlows.first { runs -> runs.none { it.id == flow.id } } }
                }
                flows.delete(flow.id)
            }
        }
    }

    @Test
    fun guardedTapCompletesTwentyTimesOnACleanFixture() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            val button = TargetSpec(Locator.Node(app, resourceId = context.resources.getResourceName(R.id.fixture_confirm)))
            val counter = TargetSpec(Locator.Node(app, resourceId = context.resources.getResourceName(R.id.fixture_count)))
            val tap = Action("repeatable-tap", ActionType.UI_TAP, Json.encodeToJsonElement(UiTapConfig(button)).jsonObject,
                0, true, ActionPolicy(
                    preconditions = listOf(UiPredicate.TextEquals(counter, context.getString(R.string.fixture_count, 0))),
                    postconditions = listOf(UiPredicate.TextEquals(counter, context.getString(R.string.fixture_count, 1))),
                    stableMs = 0,
                ))
            val flow = base.copy(actions = listOf(tap))
            val interpreter = FlowInterpreter(executors.associateBy { it.supportedType })
            repeat(20) { index ->
                if (index > 0) scenario.recreate()
                observeFixture(app)
                val reports = mutableListOf<StepReport>()
                val result = interpreter.execute(flow, onStep = { reports += it })
                assertEquals("Trial ${index + 1}: $result", InterpreterResult.Success, result)
                assertEquals(UiTapExecutor.NOTE_VERIFIED, reports.single().note)
                scenario.onActivity { assertEquals("Trial ${index + 1}", 1, it.clicks) }
            }
        }
    }

    @Test
    fun bundledOcrQueriesEnglishAndTraditionalChineseFromCanvas() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            scenario.onActivity { activity ->
                val chart = object : View(activity) {
                    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.BLACK
                        textSize = 84f
                    }

                    override fun onDraw(canvas: Canvas) {
                        canvas.drawColor(Color.WHITE)
                        canvas.drawText("NEXFLOW", width * 0.15f, height * 0.30f, ink)
                        canvas.drawText("繁體中文", width * 0.15f, height * 0.65f, ink)
                    }
                }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                activity.addContentView(chart, ViewGroup.LayoutParams(-1, -1))
            }
            observeFixture(app)
            delay(250)
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            fun read(id: String, text: String, language: OcrLanguage, roi: Region, order: Int): Action {
                val target = TargetSpec(Locator.Ocr(app, TextMatch(TextMatchMode.EXACT, text), language, roi = roi))
                val config = UiQueryConfig(QueryProperty.TEXT, QuerySource.OCR, id, target = target)
                return Action(id, ActionType.UI_QUERY, Json.encodeToJsonElement(config).jsonObject, order, true)
            }
            val english = read("english", "NEXFLOW", OcrLanguage.LATIN, Region(0.05, 0.10, 0.9, 0.45), 0)
            val chinese = read("chinese", "繁體中文", OcrLanguage.ZH, Region(0.05, 0.50, 0.9, 0.80), 1)
            val collect = Action("collect", ActionType.TOAST, emptyMap(), 2, true)
            val observed = mutableMapOf<String, String>()
            val executor = object : ActionExecutor {
                override val supportedType = ActionType.TOAST
                override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
                    observed.putAll(variables)
                    return ActionResult.Success
                }
            }
            val flow = base.copy(
                actions = listOf(english, chinese, collect),
                variables = listOf(Variable("english", VariableType.STRING, ""), Variable("chinese", VariableType.STRING, "")),
            )
            val interpreter = FlowInterpreter(executors.associateBy { it.supportedType } + (ActionType.TOAST to executor))
            val result = interpreter.execute(flow)
            val error = (result as? InterpreterResult.Failure)?.let { LogText.debug(it.message) }.orEmpty()
            assertEquals(error, InterpreterResult.Success, result)
            assertEquals("NEXFLOW", observed["english"])
            assertEquals("繁體中文", observed["chinese"])
        }
    }

    @Test
    fun importedTemplateMatchesWithinRoiAndRejectsTwoEqualCandidates() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            val root = Files.createTempDirectory(context.cacheDir.toPath(), "template-fixture-").toFile()
            val icon = androidx.core.graphics.createBitmap(64, 64)
            var renderedScene: View? = null
            val paint = Paint().apply { color = Color.BLACK }
            Canvas(icon).apply {
                drawColor(Color.WHITE)
                drawRect(7f, 7f, 54f, 16f, paint)
                drawRect(7f, 7f, 16f, 53f, paint)
                drawCircle(42f, 43f, 11f, paint)
            }
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            val imageFile = File(root, "fixture.png")
            imageFile.outputStream().use { assertTrue(icon.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val hash = MessageDigest.getInstance("SHA-256").digest(imageFile.readBytes())
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val asset = FlowAsset("fixture-icon", "assets/fixture.png", "image/png", hash, 64, 64)
            val locator = Locator.Image(app, asset.id, listOf(0.75, 1.0, 1.25), roi = Region(0.05, 0.15, 0.55, 0.45))
            val step = Action("match-image", ActionType.UI_ASSERT, Json.encodeToJsonElement(UiAssertConfig).jsonObject,
                0, true, ActionPolicy(preconditions = listOf(UiPredicate.TargetPresent(TargetSpec(locator))), stableMs = 0))
            val flow = base.copy(id = UUID.randomUUID().toString(), actions = listOf(step), metadata = checkNotNull(base.metadata).copy(
                requirements = FlowRequirements("1.8.0", listOf("github"), listOf("ui.foreground", "ui.screenshot", "ui.template")),
                assets = listOf(asset),
            ))
            try {
                val flowFile = File(root, "flow.json").apply { writeText(FlowSerializer.encode(flow.toFlowJson())) }
                val pack = File(root, "fixture.flowpack")
                NexArchive.write(pack, NexArchiveKind.FLOW_PACK, mapOf(
                    "flow.json" to NexArchiveSource(flowFile, "application/json"),
                    asset.path to NexArchiveSource(imageFile, asset.mimeType),
                ))
                pack.inputStream().use { input ->
                    assets.open(input).use { verified -> assets.importPack(verified) { flows.save(flow) } }
                }
                scenario.onActivity { activity ->
                    val scene = object : View(activity) {
                        override fun onDraw(canvas: Canvas) {
                            canvas.drawColor(Color.WHITE)
                            canvas.drawBitmap(icon, width * 0.2f, height * 0.25f, null)
                            canvas.drawBitmap(icon, width * 0.7f, height * 0.25f, null)
                        }
                    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                    renderedScene = scene
                    activity.addContentView(scene, ViewGroup.LayoutParams(-1, -1))
                }
                observeFixture(app)
                delay(250)
                val result = FlowInterpreter(executors.associateBy { it.supportedType }).execute(flow)
                val error = (result as? InterpreterResult.Failure)?.let { LogText.debug(it.message) }.orEmpty()
                assertEquals(error, InterpreterResult.Success, result)
                val ambiguous = imageReader.resolve(observeFixture(app), TargetSpec(locator.copy(roi = null)), listOf(asset))
                assertEquals(UiResult.Failed(UiFailure.AMBIGUOUS, 2), ambiguous)
            } finally {
                flows.delete(flow.id)
                scenario.onActivity {
                    renderedScene?.let { scene -> (scene.parent as? ViewGroup)?.removeView(scene) }
                }
                icon.recycle()
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun regionStabilityComparesTwoVerifiedFramesOnTheDevice() = withFixtureActivity {
        runBlocking {
            val app = context.packageName
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            val step = Action(
                "stable-regions", ActionType.UI_ASSERT, Json.encodeToJsonElement(UiAssertConfig).jsonObject,
                0, true, ActionPolicy(
                    preconditions = listOf(
                        UiPredicate.RegionStable(app, Region(0.1, 0.2, 0.4, 0.4)),
                        UiPredicate.RegionStable(app, Region(0.4, 0.2, 0.8, 0.4)),
                    ),
                ),
            )
            observeFixture(app)
            val result = FlowInterpreter(executors.associateBy { it.supportedType })
                .execute(base.copy(actions = listOf(step)))
            assertEquals(InterpreterResult.Success, result)
        }
    }

    @Test
    fun typedEditorSavesTheOriginalPendingStepFromFlowDetail() = withFixtureActivity { scenario ->
        runBlocking {
            val app = context.packageName
            val source = instrumentation.context.assets.open("flows/v2-ui-tap-needs-binding.flow")
                .use(FlowSerializer::readDocument).replace("com.nexflow.fixture", app)
            val base = FlowSerializer.decodeForVersion(source, 2).getOrThrow().toDomain()
            val step = base.actions.single().copy(
                type = ActionType.UI_LONG_PRESS,
                configJson = Json.parseToJsonElement("""{"duration_ms":500}""").jsonObject,
                policy = null,
            )
            val flow = base.copy(id = UUID.randomUUID().toString(), actions = listOf(step),
                metadata = checkNotNull(base.metadata).copy(requirements = FlowRequirements(
                    "1.8.0", listOf("github"), listOf("ui.foreground", "ui.gestures"),
                )))
            assertTrue(flows.insertIfAbsent(flow))
            var overlay: ComposeView? = null
            try {
                scenario.onActivity { activity ->
                    val editor = FlowDetailViewModel(
                        SavedStateHandle(mapOf("flowId" to flow.id, "focus" to step.id)),
                        flows, globalVariables, engine, permissionChecker, shortcutSyncManager,
                    )
                    val view = ComposeView(activity).apply {
                        setContent { MaterialTheme { FlowDetailScreen(vm = editor, onBack = {}) } }
                    }
                    overlay = view
                    activity.addContentView(view, ViewGroup.LayoutParams(-1, -1))
                }
                val label = context.getString(R.string.fd_typed_config)
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isNotEmpty()
                }
                val resourceId = context.resources.getResourceName(R.id.fixture_confirm)
                val target = TargetSpec(Locator.Node(app, resourceId = resourceId))
                val config = Json.encodeToString(UiLongPressConfig.serializer(), UiLongPressConfig(target, 750))
                compose.onNode(hasSetTextAction() and hasText(label)).performTextReplacement(config)
                compose.onNodeWithText(context.getString(R.string.fd_typed_complete_binding)).performScrollTo().performClick()
                compose.onNodeWithText(context.getString(R.string.action_save)).performClick()
                compose.waitUntil(10_000) { compose.onAllNodes(hasText(label)).fetchSemanticsNodes().isEmpty() }

                val saved = checkNotNull(flows.getById(flow.id))
                val updated = saved.actions.single()
                assertFalse(saved.enabled)
                assertEquals(step.id, updated.id)
                assertEquals(BindingStatus.VERIFIED, updated.origin?.bindingStatus)
                assertEquals(UiLongPressConfig(target, 750), V2Actions.decode(updated.type.name, updated.configJson, "/config"))
            } finally {
                scenario.onActivity {
                    overlay?.let { view ->
                        view.disposeComposition()
                        (view.parent as? ViewGroup)?.removeView(view)
                    }
                }
                flows.delete(flow.id)
            }
        }
    }

    private fun calibrateWithEditor(
        scenario: ActivityScenario<UiDriverFixtureActivity>,
        importer: ImportViewModel,
        resourceId: String,
        createEditor: (String, String) -> FlowDetailViewModel,
    ) {
        lateinit var overlay: ComposeView
        scenario.onActivity { activity ->
            overlay = ComposeView(activity).apply {
                setContent {
                    var editor by remember { mutableStateOf<FlowDetailViewModel?>(null) }
                    val nav = rememberNavController()
                    MaterialTheme {
                        NavHost(nav, startDestination = "review") {
                            composable("review") {
                                ImportReviewHost(importer) { flowId, actionId ->
                                    editor = createEditor(flowId, actionId)
                                    nav.navigate("editor")
                                }
                            }
                            composable("editor") {
                                editor?.let { current -> FlowDetailScreen(vm = current, onBack = { nav.popBackStack() }) }
                            }
                        }
                    }
                }
            }
            activity.addContentView(overlay, ViewGroup.LayoutParams(-1, -1))
        }
        try {
            compose.onNodeWithText(context.getString(R.string.import_review_fix)).performClick()
            val title = context.getString(R.string.fd_tap_target_title)
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText(title)).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText(title).assertIsDisplayed()
            val save = compose.onNodeWithText(context.getString(R.string.action_save))
            save.assertIsNotEnabled()
            compose.onNode(hasSetTextAction() and hasText(context.getString(R.string.fd_tap_target_id)))
                .performTextInput(resourceId)
            save.performClick()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText(title)).fetchSemanticsNodes().isEmpty()
            }

            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            val completion = context.getString(R.string.flows_import_complete)
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText(completion)).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, importer.result.value?.imported)
            assertTrue(importer.result.value?.warnings.orEmpty().none { it.code == ImportWarnings.NEEDS_BINDING })
        } finally {
            scenario.onActivity {
                overlay.disposeComposition()
                (overlay.parent as? ViewGroup)?.removeView(overlay)
            }
        }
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

    private fun withFixtureActivity(test: (ActivityScenario<UiDriverFixtureActivity>) -> Unit) {
        ActivityScenario.launch<UiDriverFixtureActivity>(
            Intent(context, UiDriverFixtureActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ).use { scenario -> withFixtureAccessibility { test(scenario) } }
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
        val service = ComponentName(context, NexFlowAccessibilityService::class.java)
        val servicesKey = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val enabledKey = Settings.Secure.ACCESSIBILITY_ENABLED
        val originalServices = Settings.Secure.getString(resolver, servicesKey)
        val originallyEnabled = Settings.Secure.getString(resolver, enabledKey)
        fun String?.names() = orEmpty().split(':').filter(String::isNotBlank)
        fun List<String>.otherServices() = filterNot { ComponentName.unflattenFromString(it) == service }

        val originalNames = originalServices.names()
        val originalOthers = originalNames.otherServices()
        val originallyListed = originalNames.size != originalOthers.size

        fun writeSettings(names: String?, enabled: String? = null, setGlobal: Boolean = enabled != null) {
            automation.adoptShellPermissionIdentity(Manifest.permission.WRITE_SECURE_SETTINGS)
            try {
                assertTrue(Settings.Secure.putString(resolver, servicesKey, names))
                if (setGlobal) assertTrue(Settings.Secure.putString(resolver, enabledKey, enabled))
            } finally {
                automation.dropShellPermissionIdentity()
            }
        }

        fun enableFixtureService() {
            val others = Settings.Secure.getString(resolver, servicesKey).names().otherServices()
            writeSettings((others + service.flattenToString()).joinToString(":"), "1")
        }

        fun reconnectFixtureService() {
            val others = Settings.Secure.getString(resolver, servicesKey).names().otherServices()
            writeSettings(others.joinToString(":"))
            val manager = checkNotNull(context.getSystemService(AccessibilityManager::class.java))
            val deadline = SystemClock.uptimeMillis() + 3_000
            fun stillEnabled() = manager.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { ComponentName.unflattenFromString(it.id) == service }
            while ((stillEnabled() || driver.hasConnection()) && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50)
            }
            check(!stillEnabled() && !driver.hasConnection()) { "The isolated test service did not unbind" }
            enableFixtureService()
        }

        fun awaitConnection(): Boolean {
            val deadline = SystemClock.uptimeMillis() + 10_000
            while (!driver.hasConnection() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
            return driver.hasConnection()
        }

        try {
            // Instrumentation can restart the target process with a stale service binding.
            // Keep a ready connection between tests. Rapidly toggling it can cause Android to
            // delay rebinding even though its setting is enabled.
            if (!originallyListed) enableFixtureService()
            if (!awaitConnection()) reconnectFixtureService()
            check(awaitConnection()) { "The isolated accessibility service did not reconnect" }
            test()
        } finally {
            val currentServices = Settings.Secure.getString(resolver, servicesKey)
            val currentEnabled = Settings.Secure.getString(resolver, enabledKey)
            val currentOthers = currentServices.names().otherServices()
            if (currentOthers == originalOthers) {
                if (currentServices != originalServices || currentEnabled != originallyEnabled) {
                    writeSettings(originalServices, originallyEnabled, setGlobal = true)
                }
            } else {
                val restored = if (originallyListed) currentOthers + service.flattenToString() else currentOthers
                if (currentServices.names() != restored) writeSettings(restored.joinToString(":"))
            }
        }
    }
}
