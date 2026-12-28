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
package com.nexflow.share

import java.io.File
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.nexflow.image.ImageOps
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.outlined.Image
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.Image
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.ui.common.FlowIcons
import com.nexflow.ui.common.SettingsGroup
import com.nexflow.ui.common.SettingsItem

/**
 * Picks the flow that gets a shared text or picture, letting the user correct the text first. The
 * same sheet serves the share menu and the Run button of a flow that expects shared content.
 *
 * @param flows null while still loading.
 */
private const val PREVIEW_EDGE = 1024

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareSheet(
    initialText: String,
    truncated: Boolean,
    flows: List<Flow>?,
    onPick: (flow: Flow, text: String) -> Unit,
    onDismiss: () -> Unit,
    showText: Boolean = true,
    image: File? = null,
    onPickImage: (() -> Unit)? = null,
) {
    val preview by produceState<Bitmap?>(null, image) {
        value = image?.let { file ->
            withContext(Dispatchers.Default) { runCatching { ImageOps.decode(file, PREVIEW_EDGE) }.getOrNull() }
        }
    }
    // Not saveable: a long share would not fit in the saved state, and the Intent brings it back.
    var text by remember(initialText) { mutableStateOf(initialText) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        RejectObscuredTouches()
        ShareSheetContent(
            text = text,
            truncated = truncated,
            flows = flows,
            onTextChange = { text = it.take(MAX_SHARED_TEXT) },
            onPick = { onPick(it, text) },
            modifier = Modifier.imePadding(),
            showText = showText,
            preview = preview,
            onPickImage = onPickImage,
            // A flow that only takes a picture has nothing to run on until there is one.
            canRun = showText || image != null,
        )
    }
}

/**
 * Tapping a flow here runs it, and any app can open this sheet by sharing something. Without this,
 * that app could draw over the sheet and collect the tap. Set on the root of the sheet's own window.
 */
@Composable
private fun RejectObscuredTouches() {
    val view = LocalView.current
    DisposableEffect(view) {
        view.rootView.filterTouchesWhenObscured = true
        onDispose {}
    }
}

@Composable
internal fun ShareSheetContent(
    text: String,
    truncated: Boolean,
    flows: List<Flow>?,
    onTextChange: (String) -> Unit,
    onPick: (Flow) -> Unit,
    modifier: Modifier = Modifier,
    showText: Boolean = true,
    preview: Bitmap? = null,
    onPickImage: (() -> Unit)? = null,
    canRun: Boolean = true,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 16.dp),
    ) {
        Text(
            text = stringResource(R.string.share_sheet_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(horizontal = 24.dp),
        )
        if (showText) {
            TextField(
                value = text,
                onValueChange = onTextChange,
                modifier = Modifier.fillMaxWidth().padding(start = 16.dp, top = 12.dp, end = 16.dp),
                maxLines = 6,
                shape = RoundedCornerShape(20.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceBright,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        }
        if (preview != null) {
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                // Sized to the picture itself, so the rounded corners are the picture's and not those
                // of an empty band around it.
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(start = 16.dp, top = 12.dp, end = 16.dp)
                    .heightIn(max = 240.dp)
                    .aspectRatio(preview.width / preview.height.toFloat())
                    .clip(RoundedCornerShape(20.dp)),
            )
        }
        if (onPickImage != null) {
            SettingsGroup(title = null, modifier = Modifier.padding(top = 12.dp)) {
                item { shapes ->
                    SettingsItem(
                        shapes = shapes,
                        title = stringResource(R.string.share_pick_image),
                        leading = { Icon(Icons.Outlined.Image, contentDescription = null) },
                        onClick = onPickImage,
                    )
                }
            }
        }
        if (truncated) {
            Text(
                text = pluralStringResource(R.plurals.share_truncated, MAX_SHARED_TEXT, MAX_SHARED_TEXT),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(start = 32.dp, top = 8.dp, end = 32.dp),
            )
        }
        if (flows != null && flows.isEmpty()) {
            Text(
                text = stringResource(R.string.share_no_flows),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 24.dp, top = 16.dp, end = 24.dp),
            )
        }
        SettingsGroup(title = stringResource(R.string.share_pick_flow)) {
            flows.orEmpty().forEach { flow ->
                item { shapes ->
                    SettingsItem(
                        shapes = shapes,
                        title = flow.name,
                        leading = {
                            Icon(
                                FlowIcons.vector(flow.icon),
                                contentDescription = null,
                                tint = FlowIcons.color(flow.iconColor) ?: MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(24.dp),
                            )
                        },
                        trailing = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
                        enabled = canRun,
                        onClick = { onPick(flow) },
                    )
                }
            }
        }
    }
}
