package com.nexflow.ui.globalvars

import android.content.Context
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.R
import com.nexflow.core.automation.model.GlobalVariable
import com.nexflow.core.automation.repository.GlobalVariableRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Turning the phone must not close the dialog or lose what was typed in it. */
@RunWith(AndroidJUnit4::class)
class GlobalVariableDialogRestoreTest {

    @get:Rule
    val compose = createComposeRule()

    private val context = ApplicationProvider.getApplicationContext<Context>()

    private object Empty : GlobalVariableRepository {
        override fun observeAll(): Flow<List<GlobalVariable>> = flowOf(emptyList())
        override suspend fun currentValues(): Map<String, String> = emptyMap()
        override suspend fun save(variable: GlobalVariable, originalName: String?) = Unit
        override suspend fun updateValue(name: String, value: String) = Unit
        override suspend fun delete(name: String) = Unit
    }

    @Test
    fun `the new variable dialog and its input come back after recreation`() {
        val viewModel = GlobalVariablesViewModel(Empty, mockk(relaxed = true))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { GlobalVariablesScreen(onBack = {}, vm = viewModel) }
        compose.onNodeWithContentDescription(context.getString(R.string.gv_add)).performClick()
        compose.onNodeWithText(context.getString(R.string.field_name)).performTextInput("home_count")

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText(context.getString(R.string.gv_new)).assertExists()
        compose.onNodeWithText("home_count").assertExists()
    }
}
