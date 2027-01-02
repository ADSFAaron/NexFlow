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
package com.nexflow.executor

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.BuildConfig
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.interpreter.FlowInterpreter
import com.nexflow.core.automation.interpreter.InterpreterResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.ExecutionStatus
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.flowschema.FlowCatalog
import com.nexflow.di.NetworkModule
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import javax.inject.Inject
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/**
 * Every step type with what a person, an imported file or a variable can put into it. A run has to
 * end, and anything other than success has to carry a reason.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@UninstallModules(NetworkModule::class)
@RunWith(AndroidJUnit4::class)
@Config(application = HiltTestApplication::class)
class HostileConfigTest {

    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val files = TemporaryFolder()

    @BindValue
    @JvmField
    val http: HttpClient = HttpClient(MockEngine { respond("") })

    @Inject
    lateinit var executors: Set<@JvmSuppressWildcards ActionExecutor>

    @Before
    fun setUp() {
        hilt.inject()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        // As on a phone: starting something no app handles throws.
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).checkActivities(true)
        // Every phone has these two screens.
        val settings = ComponentName("com.android.settings", "com.android.settings.Settings")
        shadowOf(app.packageManager).addActivityIfNotPresent(settings)
        listOf(Settings.ACTION_BLUETOOTH_SETTINGS, Settings.Panel.ACTION_WIFI).forEach { action ->
            val filter = IntentFilter(action).apply { addCategory(Intent.CATEGORY_DEFAULT) }
            shadowOf(app.packageManager).addIntentFilterForActivity(settings, filter)
        }
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    /** The case in progress, so a run that hangs can be named. */
    private var label = ""

    @Test
    fun `no setting crashes a step, hangs it or leaves a problem unexplained`() {
        val problems = linkedSetOf<String>()
        try {
            runTest(timeout = 2.minutes) { tryEverything(problems) }
        } catch (e: AssertionError) {
            throw AssertionError("never finished: $label", e)
        }
        assertEquals("", problems.joinToString("\n"))
    }

    private suspend fun tryEverything(problems: MutableSet<String>) {
        val interpreter = FlowInterpreter(executors.associateBy { it.supportedType })
        var cases = 0

        for (type in ActionType.entries) {
            val entry = FlowCatalog.bundled.actions[type.name] ?: continue
            if (BuildConfig.FLAVOR !in entry.flavors || type in CLOSERS) continue
            val base = entry.keys.mapValues { (_, key) -> key.values?.firstOrNull() ?: key.min?.toString() ?: "1" }
            val configs = buildList {
                add(emptyMap())
                add(base)
                for ((hostile, value) in HOSTILE) {
                    for (key in base.keys) add(base + (key to value))
                    add(base.mapValues { value })
                }
            }
            for (config in configs.distinct()) {
                cases++
                label = "$type ${config.mapValues { (_, v) -> name(v) }}"
                val started = TimeSource.Monotonic.markNow()
                val result = try {
                    interpreter.execute(
                        flow(type, sandboxed(type, config)),
                        onStep = { step ->
                            val reason = if (step.status == ExecutionStatus.FAIL) step.errorMessage else step.note
                            if (step.status != ExecutionStatus.SUCCESS && reason.isNullOrBlank()) {
                                problems += "$label: ${step.status} without a reason"
                            }
                        },
                    )
                } catch (e: Throwable) {
                    problems += "$label: threw $e"
                    continue
                }
                if (result is InterpreterResult.Failure) {
                    if (result.message.isBlank()) problems += "$label: failed without a reason"
                    if ("action_threw" in result.message || "no_executor" in result.message) {
                        problems += "$type: ${result.message.take(200)}"
                    }
                }
                if (started.elapsedNow().inWholeSeconds >= 5) problems += "$label: took ${started.elapsedNow()}"
            }
        }

        println("$cases cases")
    }

    private fun name(value: String) = HOSTILE.entries.firstOrNull { it.value == value }?.key ?: value

    /** A relative path would be written into the project: the JVM's working directory is the module. */
    private fun sandboxed(type: ActionType, config: Map<String, String>): Map<String, String> {
        val path = config["path"].orEmpty()
        if (type != ActionType.WRITE_FILE || path.isBlank()) return config
        return config + ("path" to "${files.root.path}/$path")
    }

    /** The step, inside the smallest block that lets it run when it opens one. */
    private fun flow(type: ActionType, config: Map<String, String>): Flow {
        fun step(i: Int, type: ActionType, config: Map<String, String> = emptyMap()) =
            Action("a$i", type, config, i, true)
        val first = step(0, type, config)
        val actions = when (type) {
            ActionType.IF_BLOCK -> listOf(first, step(1, ActionType.TOAST), step(2, ActionType.END_IF))
            ActionType.REPEAT_BLOCK -> listOf(first, step(1, ActionType.TOAST), step(2, ActionType.END_REPEAT))
            ActionType.SHOW_MENU -> listOf(first, step(1, ActionType.MENU_CASE), step(2, ActionType.END_MENU))
            else -> listOf(first)
        }
        return Flow(
            id = "f", schemaVersion = 2, name = "hostile", description = "", author = null,
            tags = emptyList(), enabled = true, createdAt = 0L, updatedAt = 0L, triggers = emptyList(),
            triggerLogic = TriggerLogic.ANY, conditions = emptyList(), actions = actions, variables = emptyList(),
        )
    }

    private companion object {
        /** Only ever met as part of a block; [RandomBlockStructureTest] covers the shapes. */
        val CLOSERS = setOf(
            ActionType.ELSE_BLOCK, ActionType.END_IF, ActionType.END_REPEAT,
            ActionType.MENU_CASE, ActionType.END_MENU,
        )

        val HOSTILE = mapOf(
            "empty" to "",
            "spaces" to "   ",
            "negative" to "-1",
            "zero" to "0",
            "huge" to "99999999999999999999",
            "exponent" to "1e999999999",
            "nan" to "NaN",
            "long" to "x".repeat(100_000),
            "unknownVar" to "{{nope}}",
            "garbage" to "\u0000\uFFFF{{((\"",
            "traversal" to "../../../../etc/passwd",
            "cjk" to "中文 空白",
        )
    }
}
