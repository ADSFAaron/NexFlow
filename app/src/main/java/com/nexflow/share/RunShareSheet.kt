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

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nexflow.R
import com.nexflow.core.automation.model.Flow
import com.nexflow.image.FlowImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The Run button of a flow that expects something shared: type it, or pick the picture. */
@Composable
fun RunShareSheet(
    flow: Flow,
    onRun: (triggerVariables: Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val images = remember(context) { FlowImages(context) }
    val scope = rememberCoroutineScope()
    var picture by remember { mutableStateOf<File?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                val imported = withContext(Dispatchers.IO) { images.import(uri) }
                if (imported == null) {
                    Toast.makeText(context, R.string.share_image_failed, Toast.LENGTH_LONG).show()
                } else {
                    picture?.delete()
                    picture = imported
                }
            }
        }
    }
    ShareSheet(
        initialText = "",
        truncated = false,
        flows = listOf(flow),
        onPick = { _, text -> onRun(shareVariables(text, title = "", image = picture?.absolutePath.orEmpty())) },
        onDismiss = {
            picture?.delete()
            onDismiss()
        },
        showText = flow.accepts(ShareKind.TEXT),
        image = picture,
        onPickImage = if (flow.accepts(ShareKind.IMAGE)) {
            { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        } else {
            null
        },
    )
}
