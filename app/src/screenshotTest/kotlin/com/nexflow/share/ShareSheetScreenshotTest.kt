package com.nexflow.share

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import com.android.tools.screenshot.PreviewTest
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.ui.LocaleThemePreviews
import com.nexflow.ui.theme.NexFlowTheme

private fun flow(id: String, name: String) = Flow(
    id = id, schemaVersion = 2, name = name, description = "", author = null, tags = emptyList(),
    enabled = true, createdAt = 0L, updatedAt = 0L, triggers = emptyList(), triggerLogic = TriggerLogic.ANY,
    conditions = emptyList(), actions = emptyList(), variables = emptyList(),
)

/** The inside of the share sheet; the sheet itself is a window the renderer doesn't draw. */
@Composable
private fun SharePreview(truncated: Boolean, flows: List<Flow>) {
    NexFlowTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            ShareSheetContent(
                text = "https://example.com/an/article/worth/reading",
                truncated = truncated,
                flows = flows,
                onTextChange = {},
                onPick = {},
            )
        }
    }
}

/** A picture flow run from the app, before a picture is chosen: its tile cannot be tapped yet. */
@PreviewTest
@LocaleThemePreviews
@Composable
fun ShareSheetPickImage() {
    NexFlowTheme(dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            ShareSheetContent(
                text = "",
                truncated = false,
                flows = listOf(flow("a", "Add my watermark")),
                onTextChange = {},
                onPick = {},
                showText = false,
                onPickImage = {},
                canRun = false,
            )
        }
    }
}

@PreviewTest
@LocaleThemePreviews
@Composable
fun ShareSheetWithFlows() = SharePreview(false, listOf(flow("a", "Save to reading list"), flow("b", "Send to my PC")))

@PreviewTest
@LocaleThemePreviews
@Composable
fun ShareSheetTruncatedNoFlows() = SharePreview(true, emptyList())
