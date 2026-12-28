package com.nexflow.share

import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog

@RunWith(AndroidJUnit4::class)
class ShareSheetTest {

    @get:Rule
    val rule = createComposeRule()

    private val picked = mutableListOf<Pair<String, String>>()

    private fun show() {
        val flow = Flow(
            id = "f1", schemaVersion = 2, name = "Save link", description = "", author = null, tags = emptyList(),
            enabled = true, createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
            conditions = emptyList(), actions = emptyList(), variables = emptyList(),
        )
        rule.setContent {
            ShareSheet(
                initialText = "as received",
                truncated = false,
                flows = listOf(flow),
                onPick = { chosen, text -> picked += chosen.id to text },
                onDismiss = {},
            )
        }
    }

    @Test
    fun `nothing is picked until a flow is tapped, and it gets the edited text`() {
        show()
        rule.onNode(hasSetTextAction()).performTextReplacement("edited")
        assertEquals(emptyList<Pair<String, String>>(), picked)

        rule.onNodeWithText("Save link").performClick()

        assertEquals(listOf("f1" to "edited"), picked)
    }

    @Test
    fun `the sheet's own window refuses touches while something is drawn over it`() {
        show()
        rule.waitForIdle()

        assertTrue(ShadowDialog.getLatestDialog().window!!.decorView.filterTouchesWhenObscured)
    }
}
