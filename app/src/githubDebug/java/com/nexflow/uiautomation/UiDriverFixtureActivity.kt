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

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.nexflow.R
import com.nexflow.core.automation.execution.FlowRunScheduler
import com.nexflow.core.automation.execution.ScheduledRun
import com.nexflow.core.automation.ui.UiResult
import com.nexflow.core.flowschema.FlowExecution
import com.nexflow.core.flowschema.Locator
import com.nexflow.core.flowschema.TargetSpec
import com.nexflow.permissions.PermissionIntents
import com.nexflow.permissions.SpecialAccess
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class UiDriverFixtureActivity : ComponentActivity() {
    @Inject lateinit var driver: AndroidUiNodeDriver

    var clicks: Int = 0
        private set

    var longPresses: Int = 0
        private set

    var checkedChanges: Int = 0
        private set

    private val scheduler = FlowRunScheduler()
    private lateinit var status: TextView
    private lateinit var targets: Spinner
    private lateinit var tryTap: Button
    private var targetIds = emptyList<String>()
    private var current: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val inset = (resources.displayMetrics.density * 16).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(inset, inset, inset, inset)
        }
        val count = TextView(this).apply {
            id = R.id.fixture_count
            text = getString(R.string.fixture_count, clicks)
        }
        container.addView(TextView(this).apply {
            textSize = 22f
            setText(R.string.fixture_title)
            isAccessibilityHeading = true
        })
        container.addView(count)
        for (buttonId in listOf(R.id.fixture_confirm, R.id.fixture_duplicate)) {
            container.addView(Button(this).apply {
                id = buttonId
                setAllCaps(false)
                setText(R.string.fixture_confirm)
                setOnLongClickListener {
                    longPresses++
                    true
                }
                setOnClickListener {
                    clicks++
                    count.text = getString(R.string.fixture_count, clicks)
                }
            })
        }

        container.addView(EditText(this).apply {
            id = R.id.fixture_text
            contentDescription = getString(R.string.fixture_text_label)
            setSingleLine()
            showSoftInputOnFocus = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        })
        container.addView(CheckBox(this).apply {
            id = R.id.fixture_checked
            setText(R.string.fixture_checked_label)
            setOnCheckedChangeListener { _, _ -> checkedChanges++ }
        })

        container.addView(button(R.id.fixture_enable_service, R.string.fixture_enable_service) {
            PermissionIntents.forSpecial(this, SpecialAccess.ACCESSIBILITY)?.let(::startActivity)
        })
        container.addView(button(R.id.fixture_find_targets, R.string.fixture_find_targets, ::findTargets))
        targets = Spinner(this).apply {
            id = R.id.fixture_target_picker
            visibility = View.GONE
            contentDescription = getString(R.string.fixture_target_picker)
        }
        container.addView(targets)
        tryTap = button(R.id.fixture_try_tap, R.string.fixture_try_tap, ::tryTap).apply { isEnabled = false }
        container.addView(tryTap)
        status = TextView(this).apply {
            id = R.id.fixture_status
            setText(R.string.fixture_instructions)
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        container.addView(status)
        setContentView(ScrollView(this).apply { addView(container) })
    }

    private fun button(id: Int, text: Int, onClick: () -> Unit): Button = Button(this).apply {
        this.id = id
        setAllCaps(false)
        setText(text)
        setOnClickListener { onClick() }
    }

    private fun findTargets() = launchWhenIdle {
        val found = driver.observe(packageName)
        if (found is UiResult.Failed) {
            showFailure(found)
            return@launchWhenIdle
        }
        val fixtureIds = listOf(R.id.fixture_confirm, R.id.fixture_duplicate).map(resources::getResourceName).toSet()
        val nodes = (found as UiResult.Available).value.nodes.filter {
            it.resourceId in fixtureIds && it.visible && it.enabled && it.clickable
        }
        targetIds = nodes.mapNotNull { it.resourceId }
        val labels = nodes.map { node -> "${node.text} · ${node.resourceId?.substringAfterLast('/')}" }
        targets.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        targets.visibility = if (targetIds.isEmpty()) View.GONE else View.VISIBLE
        tryTap.isEnabled = targetIds.isNotEmpty()
        status.text = getString(R.string.fixture_targets_found, targetIds.size)
    }

    private fun tryTap() {
        val id = targetIds.getOrNull(targets.selectedItemPosition) ?: return
        launchWhenIdle {
            val target = TargetSpec(Locator.Node(packageName, resourceId = id, enabled = true))
            val result = scheduler.run(FlowExecution(allowedPackages = listOf(packageName)), needsScreen = true) {
                when (val observed = driver.observe(packageName)) {
                    is UiResult.Failed -> observed
                    is UiResult.Available -> driver.tap(observed.value, target)
                }
            }
            when (result) {
                is ScheduledRun.Finished -> when (val dispatched = result.result) {
                    is UiResult.Available -> status.setText(R.string.fixture_dispatched)
                    is UiResult.Failed -> showFailure(dispatched)
                }
                else -> status.text = getString(R.string.fixture_failed, result.javaClass.simpleName)
            }
        }
    }

    private fun launchWhenIdle(block: suspend () -> Unit) {
        if (current?.isActive != true) current = lifecycleScope.launch { block() }
    }

    private fun showFailure(failure: UiResult.Failed) {
        status.text = getString(R.string.fixture_failed, failure.reason.name)
    }
}
