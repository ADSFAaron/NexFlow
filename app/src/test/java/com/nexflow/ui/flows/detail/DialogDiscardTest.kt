package com.nexflow.ui.flows.detail

import android.content.Context
import androidx.activity.ComponentDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.ui.flows.detail.config.ConfigField
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowDialog

/** Back must not silently throw away what was typed; with nothing typed it must just close. */
@RunWith(AndroidJUnit4::class)
class DialogDiscardTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private var dismissed = 0

    private fun pressBack() {
        compose.runOnUiThread {
            // The one on top: the latest dialog may be a question already answered and gone.
            (ShadowDialog.getShownDialogs().last { it.isShowing } as ComponentDialog).onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()
    }

    private fun text(id: Int) = compose.onNodeWithText(context.getString(id))

    private fun showForm() = compose.setContent {
        ConfigDialog(
            title = "Toast",
            fields = listOf(
                ConfigField.TextInput("message", "Message"),
                ConfigField.Dropdown("length", "Length", listOf("short" to "Short", "long" to "Long")),
            ),
            initialValues = mapOf("message" to "hello"),
            availableVariables = emptyList(),
            onConfirm = {},
            onDismiss = { dismissed++ },
        )
    }

    @Test
    fun `back closes a form nothing was typed into`() {
        showForm()

        pressBack()

        assertEquals(1, dismissed)
    }

    @Test
    fun `back asks before losing what was typed`() {
        showForm()
        compose.onNodeWithText("hello").performTextReplacement("changed")

        pressBack()

        assertEquals(0, dismissed)
        text(R.string.discard_changes_keep).performClick()
        compose.onNodeWithText("changed").assertExists()
        assertEquals(0, dismissed)

        pressBack()
        text(R.string.discard_changes_confirm).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `the cancel button does not ask`() {
        showForm()
        compose.onNodeWithText("hello").performTextReplacement("changed")

        text(R.string.action_cancel).performClick()

        assertEquals(1, dismissed)
    }

    @Test
    fun `back asks in the menu editor too`() {
        compose.setContent {
            ShowMenuConfigDialog(
                initialTitle = "",
                initialOptions = listOf("one", "two"),
                onConfirm = { _, _ -> },
                onDismiss = { dismissed++ },
            )
        }
        compose.onNodeWithText("two").performTextReplacement("three")

        pressBack()

        assertEquals(0, dismissed)
        text(R.string.discard_changes_title).assertExists()
    }
}
