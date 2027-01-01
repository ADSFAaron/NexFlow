package com.nexflow.ui.store

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.core.automation.model.ActionType
import com.nexflow.store.tools.StoreValidator.Finding
import com.nexflow.store.tools.StoreValidator.Reason
import com.nexflow.ui.flows.detail.config.info
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class StoreProblemTextTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `a step is named by its position, its label and the field's label`() {
        val info = ActionType.SEND_SMS.info(context)
        val field = info.fields.first { it.key == "number" }.label

        val text = storeProblemText(context, Finding("raw", Reason.PERSONAL_DATA, "action", 1, "SEND_SMS", "number"))

        assertEquals(
            "Step 2 · ${info.label} · $field: ${context.getString(R.string.store_problem_personal_data)}",
            text,
        )
    }

    @Test
    @Config(qualifiers = "zh-rTW")
    fun `every reason has a sentence that takes its detail`() {
        Reason.entries.forEach { reason ->
            val text = storeProblemText(context, Finding("raw", reason, detail = "X"))!!

            assertTrue(reason.name, text.isNotBlank() && "%" !in text)
        }
    }

    @Test
    fun `a line with no reason is left as it is`() {
        assertNull(storeProblemText(context, Finding("meta.json slug: taken")))
    }
}
