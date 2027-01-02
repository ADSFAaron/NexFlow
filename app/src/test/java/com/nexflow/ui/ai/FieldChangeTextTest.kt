package com.nexflow.ui.ai

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.ActionType
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.info
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FieldChangeTextTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `a change is named by the editor's field label, not the stored key`() {
        val fields = ActionType.VOLUME_ADJUST.info(context).fields
        val slider = fields.filterIsInstance<ConfigField.Slider>().single()

        val lines = fieldChangeLines(
            context, fields, listOf("volume_percent"),
            before = mapOf("volume_percent" to "50"), after = mapOf("volume_percent" to "100"),
        )

        assertEquals(listOf("${slider.label}: 50% → 100%"), lines)
    }

    @Test
    fun `a dropdown shows its option labels and a toggle shows on or off`() {
        val fields = listOf(
            ConfigField.Dropdown("mode", "Mode", listOf("a" to "Quiet", "b" to "Loud")),
            ConfigField.Toggle("keep", "Keep"),
        )

        val lines = fieldChangeLines(
            context, fields, listOf("keep", "mode"),
            before = mapOf("keep" to "false"), after = mapOf("keep" to "true", "mode" to "b"),
        )

        // An absent dropdown value reads as what the step does without it.
        assertEquals(listOf("Keep: Off → On", "Mode: Quiet → Loud"), lines)
    }

    @Test
    fun `a number and its unit make one line`() {
        val fields = listOf(
            ConfigField.UnitSlider(
                key = "time",
                label = "Wait",
                unitKey = "unit",
                units = listOf(
                    ConfigField.UnitSlider.UnitDef("ms", "ms", 0, 1000),
                    ConfigField.UnitSlider.UnitDef("s", "seconds", 0, 60),
                ),
            ),
        )

        val lines = fieldChangeLines(
            context, fields, listOf("time", "unit"),
            before = mapOf("time" to "500", "unit" to "ms"), after = mapOf("time" to "2", "unit" to "s"),
        )

        assertEquals(listOf("Wait: 500 ms → 2 seconds"), lines)
    }

    @Test
    fun `a key no field owns is still listed`() {
        val lines = fieldChangeLines(context, emptyList(), listOf("new_key"), emptyMap(), mapOf("new_key" to "x"))

        assertEquals(listOf("new_key:  → x"), lines)
    }
}
