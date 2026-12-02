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
package com.nexflow.ui.settings

import android.content.Context
import android.net.Uri
import android.widget.MediaController
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.nexflow.R
import com.nexflow.core.flowschema.DemonstrationCapture
import com.nexflow.core.flowschema.DemonstrationSync
import com.nexflow.service.DemonstrationRecorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
internal fun DemonstrationDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val recorder = remember(context) { DemonstrationRecorder.from(context) }
    val state by recorder.state.collectAsState()
    val capture = state.capture
    val scope = rememberCoroutineScope()
    var packageName by rememberSaveable { mutableStateOf("") }
    var offset by rememberSaveable { mutableStateOf("") }
    var uncertainty by rememberSaveable { mutableStateOf("") }
    var failure by rememberSaveable { mutableStateOf(false) }
    var exported by rememberSaveable { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf<Uri?>(null) }
    val sync = remember(offset, uncertainty) {
        val delta = offset.toLongOrNull()
        val spread = uncertainty.toLongOrNull()
        if (delta != null && spread != null) runCatching { DemonstrationSync(delta, spread) }.getOrNull()
        else null
    }
    val canExport = (offset.isBlank() && uncertainty.isBlank()) || sync != null
    fun export(task: suspend () -> Unit) {
        scope.launch {
            exporting = true
            failure = false
            exported = false
            try {
                task()
                exported = true
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                failure = true
            } finally {
                exporting = false
            }
        }
    }

    val createArchive = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null && capture != null && canExport) {
            export { writeDemonstration(context, uri, capture.aligned(sync)) }
        }
    }
    val chooseVideo = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            video = uri
            failure = false
            exported = false
        }
    }
    val createVideo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val source = video
        if (uri != null && source != null) export { writeDemonstrationVideo(context, source, uri) }
    }

    AlertDialog(
        onDismissRequest = { if (!exporting) onDismiss() },
        title = { Text(stringResource(R.string.demo_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    state.recording -> Text(stringResource(R.string.demo_recording))
                    capture != null -> {
                        Text(capture.header.allowedPackages.joinToString())
                        Text(stringResource(R.string.demo_preview, capture.events.size, capture.header.droppedEvents))
                        TextButton(enabled = !exporting, onClick = { chooseVideo.launch(arrayOf("video/mp4")) }) {
                            Text(stringResource(R.string.demo_choose_video))
                        }
                        video?.let { source ->
                            key(source) {
                                DemonstrationVideoPreview(source, onError = { failure = true })
                            }
                            TextButton(enabled = !exporting, onClick = { createVideo.launch("NexFlow-demo.mp4") }) {
                                Text(stringResource(R.string.demo_export_video))
                            }
                        }
                        Text(stringResource(R.string.demo_sync_help))
                        OutlinedTextField(offset, { offset = it.take(12) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.demo_offset)) })
                        OutlinedTextField(uncertainty, { uncertainty = it.take(12) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.demo_uncertainty)) })
                        if (exported) Text(stringResource(R.string.demo_exported))
                    }
                    else -> {
                        Text(stringResource(R.string.demo_instructions))
                        if (!state.connected) Text(stringResource(R.string.demo_service_required))
                        OutlinedTextField(packageName, { packageName = it.take(255) },
                            modifier = Modifier.fillMaxWidth(), singleLine = true,
                            label = { Text(stringResource(R.string.demo_target_app)) })
                    }
                }
                if (failure) Text(stringResource(R.string.demo_failed))
            }
        },
        confirmButton = {
            when {
                state.recording -> TextButton(onClick = recorder::stop) { Text(stringResource(R.string.action_stop)) }
                capture != null -> TextButton(
                    enabled = canExport && !exporting,
                    onClick = { createArchive.launch("NexFlow.nexdemo.zip") },
                ) { Text(stringResource(R.string.demo_export)) }
                else -> TextButton(
                    enabled = packageName.isNotBlank() && state.connected,
                    onClick = { failure = !recorder.start(packageName.trim()) },
                ) { Text(stringResource(R.string.demo_start)) }
            }
        },
        dismissButton = {
            if (capture != null) {
                TextButton(enabled = !exporting, onClick = {
                    recorder.discard()
                    video = null
                    offset = ""
                    uncertainty = ""
                    exported = false
                    failure = false
                }) { Text(stringResource(R.string.action_delete)) }
            }
            TextButton(enabled = !exporting, onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}

@Composable
private fun DemonstrationVideoPreview(uri: Uri, onError: () -> Unit) {
    val context = LocalContext.current
    val view = remember(context, uri) {
        VideoView(context).apply {
            val controller = MediaController(context)
            controller.setAnchorView(this)
            setMediaController(controller)
            setOnErrorListener { _, _, _ ->
                onError()
                true
            }
            setVideoURI(uri)
        }
    }
    DisposableEffect(view) {
        onDispose { view.stopPlayback() }
    }
    AndroidView(factory = { view }, modifier = Modifier.fillMaxWidth().height(168.dp))
}

private suspend fun writeDemonstrationVideo(context: Context, source: Uri, destination: Uri) =
    withContext(Dispatchers.IO) {
        require(source != destination)
        val resolver = context.contentResolver
        val staged = File.createTempFile("nexdemo-video-", ".mp4", context.cacheDir)
        try {
            val input = checkNotNull(resolver.openInputStream(source))
            input.buffered().use { stream ->
                staged.outputStream().buffered().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var total = 0L
                    while (true) {
                        ensureActive()
                        val count = stream.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= MAX_VIDEO_BYTES)
                        output.write(buffer, 0, count)
                    }
                    require(total > 0)
                }
            }
            checkNotNull(resolver.openOutputStream(destination, "w")).buffered().use { output ->
                staged.inputStream().buffered().use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                }
            }
        } finally {
            staged.delete()
        }
    }

private const val MAX_VIDEO_BYTES = 1024L * 1024 * 1024

private suspend fun writeDemonstration(context: Context, uri: Uri, capture: DemonstrationCapture) =
    withContext(Dispatchers.IO) {
        val archive = File.createTempFile("nexdemo-", ".zip", context.cacheDir)
        try {
            capture.writeArchive(archive)
            val output = checkNotNull(context.contentResolver.openOutputStream(uri, "w"))
            output.buffered().use { stream -> archive.inputStream().buffered().use { it.copyTo(stream) } }
        } finally {
            archive.delete()
        }
    }
