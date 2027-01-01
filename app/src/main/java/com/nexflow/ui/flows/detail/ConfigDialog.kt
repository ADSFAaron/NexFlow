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
package com.nexflow.ui.flows.detail

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.location.LocationManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.nfc.NfcAdapter
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Nfc
import androidx.compose.material.icons.outlined.TouchApp
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerState
import androidx.compose.material3.rememberSliderState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.canhub.cropper.CropImageContract
import com.canhub.cropper.CropImageContractOptions
import com.canhub.cropper.CropImageOptions
import com.nexflow.R
import com.nexflow.event.NfcReaderMode
import com.nexflow.ui.common.AppPickerDialog
import com.nexflow.ui.common.DiscardChangesDialog
import com.nexflow.ui.common.NexExposedMenu
import com.nexflow.ui.common.NexMenuItem
import com.nexflow.ui.common.ShortcutPickerDialog
import com.nexflow.ui.flows.detail.config.ConfigField
import com.nexflow.ui.flows.detail.config.CoordinatePickerDialog
import com.nexflow.ui.flows.detail.config.pointFrom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

// ---------------------------------------------------------------------------
// Generic config dialog
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConfigDialog(
    title: String,
    fields: List<ConfigField>,
    initialValues: Map<String, String>,
    availableVariables: List<String>,
    onConfirm: (Map<String, String>) -> Unit,
    onDismiss: () -> Unit,
    /** Shown when editing something that exists; null while adding a new one. */
    onDelete: (() -> Unit)? = null,
    /** Adding rather than editing; an existing step that cannot be deleted says so here. */
    isNew: Boolean = onDelete == null,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    // Saveable: everything the user has typed must survive rotation. The map is
    // flattened to [k1, v1, k2, v2, …] because SnapshotStateMap itself isn't bundleable.
    val values = rememberSaveable(
        initialValues,
        saver = listSaver(
            save = { map -> map.entries.flatMap { (k, v) -> listOf(k, v) } },
            restore = { flat ->
                mutableStateMapOf<String, String>().apply {
                    var i = 0
                    while (i + 1 < flat.size) {
                        put(flat[i], flat[i + 1])
                        i += 2
                    }
                }
            },
        ),
    ) {
        mutableStateMapOf<String, String>().also { map ->
            map.putAll(initialValues)
            fields.forEach { field ->
                field.preselected(isNew).forEach { (key, value) ->
                    if (key !in map) map[key] = value
                }
            }
        }
    }
    val timePickerStates = remember { mutableMapOf<String, TimePickerState>() }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    // What the form opened with, to tell whether there is anything of the user's to lose.
    fun changed(): Boolean {
        val opened = fields.flatMap { it.preselected(isNew).entries }.associate { it.key to it.value } + initialValues
        val times = timePickerStates.any { (key, state) -> clockText(state) != (opened[key] ?: DEFAULT_TIME) }
        return times || values.filterValues { it.isNotEmpty() } != opened.filterValues { it.isNotEmpty() }
    }
    val timePickerInputModes = remember { mutableStateMapOf<String, Boolean>() }

    val firstTextInputKey = remember(fields) {
        fields.firstNotNullOfOrNull { field ->
            when (field) {
                is ConfigField.TextInput -> field.key
                is ConfigField.VariableNameInput -> field.key
                else -> null
            }
        }
    }
    val firstFieldFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    LaunchedEffect(Unit) {
        if (firstTextInputKey != null) {
            // The dialog window needs a frame to attach before focus + IME take effect;
            // requestFocus() alone moves the cursor but doesn't reliably open the keyboard.
            delay(100)
            firstFieldFocusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    // Variable safety net, shared by the in-dialog banners and the Save gate. Two kinds of typo
    // are caught: a {{ref}} no known variable matches, and a `g:` SET_VARIABLE target no global
    // declares (that one has no braces, so the {{ref}} scan can't see it). Both fail silently or
    // noisily at run time, so Save stays disabled until they're fixed.
    val unknownRefs by remember(availableVariables) {
        derivedStateOf {
            val known = availableVariables.toSet()
            VARIABLE_REF_REGEX.findAll(values.values.joinToString("\n"))
                .map { it.groupValues[1].trim() }
                .filter { it.isNotEmpty() && it !in known }
                .distinct()
                .toList()
        }
    }
    val undeclaredGlobals by remember(availableVariables, fields) {
        derivedStateOf {
            val known = availableVariables.toSet()
            fields.filterIsInstance<ConfigField.VariableNameInput>()
                .mapNotNull { values[it.key]?.trim() }
                .filter { isGlobalVariable(it) && it !in known }
                .distinct()
        }
    }
    val hasVariableError = unknownRefs.isNotEmpty() || undeclaredGlobals.isNotEmpty()

    var appPickerKey by remember { mutableStateOf<String?>(null) }

    appPickerKey?.let { key ->
        AppPickerDialog(
            onSelect = { pkg ->
                values[key] = pkg
                appPickerKey = null
            },
            onDismiss = { appPickerKey = null },
        )
    }

    var shortcutPickerField by remember { mutableStateOf<ConfigField.ShortcutPicker?>(null) }

    shortcutPickerField?.let { field ->
        ShortcutPickerDialog(
            onSelect = { selection ->
                values[field.key] = selection.intentUri
                values[field.labelKey] = selection.label
                values[field.packageKey] = selection.packageName
                shortcutPickerField = null
            },
            onDismiss = { shortcutPickerField = null },
        )
    }

    AlertDialog(
        onDismissRequest = { if (changed()) confirmDiscard = true else onDismiss() },
        title = { Text(title) },
        text = {
            if (fields.isEmpty()) {
                Text(stringResource(R.string.fd_no_config_needed))
            } else {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (unknownRefs.isNotEmpty()) {
                        UnknownVariableWarning(unknownRefs)
                    }
                    if (undeclaredGlobals.isNotEmpty()) {
                        UndeclaredGlobalWarning(undeclaredGlobals)
                    }
                    fields.forEach { field ->
                        // Conditional fields (e.g. the app picker that only matters once the
                        // notification's tap action is "open app") stay out of the way until the
                        // field they depend on selects them.
                        if (!field.isVisible(values)) return@forEach
                        when (field) {
                            is ConfigField.TextInput -> {
                                VariableInsertField(
                                    value = values[field.key] ?: "",
                                    onValueChange = { values[field.key] = it },
                                    label = field.label,
                                    availableVariables = availableVariables,
                                    hint = field.hint,
                                    multiline = field.multiline,
                                    imeNext = !field.multiline,
                                    focusRequester = if (field.key == firstTextInputKey) firstFieldFocusRequester else null,
                                )
                            }

                            is ConfigField.VariableNameInput -> VariableNameField(
                                value = values[field.key] ?: "",
                                onValueChange = { values[field.key] = it },
                                label = field.label,
                                hint = field.hint,
                                knownVariables = availableVariables,
                                isUndeclaredGlobal = (values[field.key] ?: "").trim() in undeclaredGlobals,
                                focusRequester = if (field.key == firstTextInputKey) firstFieldFocusRequester else null,
                            )

                            is ConfigField.ConditionInput -> ConditionBuilderField(
                                label = field.label,
                                expression = values[field.key] ?: "",
                                onExpressionChange = { values[field.key] = it },
                                availableVariables = availableVariables,
                            )

                            is ConfigField.Dropdown -> DropdownConfigField(
                                field = field,
                                value = values[field.key] ?: field.default,
                                onValueChange = { values[field.key] = it },
                            )

                            is ConfigField.Slider -> {
                                val current = values[field.key]?.toFloatOrNull() ?: field.default.toFloat()
                                Column {
                                    Row {
                                        Text(field.label, modifier = Modifier.weight(1f))
                                        Text(
                                            "${current.toInt()}${field.unit}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                    ConfigSlider(
                                        value = current,
                                        onValueChange = { values[field.key] = it.toInt().toString() },
                                        valueRange = field.min.toFloat()..field.max.toFloat(),
                                    )
                                    // What the number lands on here, for a value whose meaning
                                    // depends on the device rather than on the flow.
                                    field.describe?.invoke(context, values)?.let { detail ->
                                        Text(
                                            detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            is ConfigField.TimePicker -> {
                                val stored = values[field.key] ?: DEFAULT_TIME
                                val parts = stored.split(":").map { it.toIntOrNull() ?: 0 }
                                val timeState = rememberTimePickerState(
                                    initialHour = parts.getOrElse(0) { 8 },
                                    initialMinute = parts.getOrElse(1) { 0 },
                                    is24Hour = true,
                                )
                                timePickerStates[field.key] = timeState
                                val isInputMode = timePickerInputModes[field.key] ?: false
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        field.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    if (isInputMode) {
                                        TimeInput(state = timeState)
                                    } else {
                                        TimePicker(state = timeState)
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.Start,
                                    ) {
                                        IconButton(
                                            onClick = { timePickerInputModes[field.key] = !isInputMode },
                                        ) {
                                            Icon(
                                                if (isInputMode) Icons.Outlined.AccessTime
                                                else Icons.Outlined.Keyboard,
                                                contentDescription = if (isInputMode) stringResource(R.string.fd_switch_to_dial) else stringResource(R.string.fd_switch_to_keyboard),
                                            )
                                        }
                                    }
                                }
                            }

                            is ConfigField.AppPicker -> {
                                val pkg = values[field.key] ?: ""
                                val appLabel = remember(pkg) {
                                    if (pkg.isBlank()) null
                                    else runCatching {
                                        context.packageManager
                                            .getApplicationLabel(
                                                context.packageManager.getApplicationInfo(pkg, 0),
                                            ).toString()
                                    }.getOrNull()
                                }
                                OutlinedButton(
                                    onClick = { appPickerKey = field.key },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        if (appLabel != null) "$appLabel  ($pkg)"
                                        else if (pkg.isNotBlank()) pkg
                                        else stringResource(R.string.fd_choose_app),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            is ConfigField.ShortcutPicker -> {
                                val storedLabel = values[field.labelKey]?.takeIf { it.isNotBlank() }
                                val pkg = values[field.packageKey]?.takeIf { it.isNotBlank() }
                                OutlinedButton(
                                    onClick = { shortcutPickerField = field },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(
                                        when {
                                            storedLabel != null && pkg != null -> "$storedLabel  ($pkg)"
                                            storedLabel != null -> storedLabel
                                            else -> stringResource(R.string.fd_choose_shortcut)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            is ConfigField.ImagePicker -> {
                                val current = values[field.key] ?: ""
                                // The stored value is a private copy under filesDir; flag it if the
                                // copy is somehow gone so the user re-picks instead of silently
                                // failing when the flow later runs.
                                val imageMissing = remember(current) {
                                    current.isNotBlank() && !File(current).exists()
                                }
                                val pickerScope = rememberCoroutineScope()
                                var copying by remember { mutableStateOf(false) }

                                // Persist the cropped image into app-private storage. Reading our own
                                // durable copy at run time means the flow keeps working even if the
                                // user later moves or deletes the original from their gallery.
                                fun persistCrop(cropped: Uri) {
                                    copying = true
                                    pickerScope.launch {
                                        try {
                                            val savedPath = withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val dir = File(context.filesDir, "wallpapers")
                                                        .apply { mkdirs() }
                                                    val dest = File(dir, "wp_${UUID.randomUUID()}.img")
                                                    context.contentResolver.openInputStream(cropped)?.use { input ->
                                                        dest.outputStream().use { input.copyTo(it) }
                                                    } ?: return@runCatching null
                                                    dest.absolutePath
                                                }.getOrNull()
                                            }
                                            if (savedPath != null) {
                                                // Drop the previous copy so re-picking doesn't pile up files.
                                                current.takeIf { it.startsWith(context.filesDir.path) }
                                                    ?.let { old -> runCatching { File(old).delete() } }
                                                values[field.key] = savedPath
                                            }
                                        } finally {
                                            copying = false
                                        }
                                    }
                                }

                                val cropLauncher = rememberLauncherForActivityResult(
                                    CropImageContract(),
                                ) { result ->
                                    if (result.isSuccessful) {
                                        result.uriContent?.let { persistCrop(it) }
                                    }
                                }

                                val imagePicker = rememberLauncherForActivityResult(
                                    ActivityResultContracts.PickVisualMedia(),
                                ) { uri ->
                                    if (uri != null) {
                                        // Lock the crop frame to THIS device's screen aspect ratio so the
                                        // wallpaper fills the screen without the system blindly centre-
                                        // cropping (and never stretched — aspect is preserved throughout).
                                        val bounds = context.getSystemService(WindowManager::class.java)
                                            .currentWindowMetrics.bounds
                                        cropLauncher.launch(
                                            CropImageContractOptions(
                                                uri,
                                                CropImageOptions(
                                                    fixAspectRatio = true,
                                                    aspectRatioX = bounds.width().coerceAtLeast(1),
                                                    aspectRatioY = bounds.height().coerceAtLeast(1),
                                                    outputCompressFormat = Bitmap.CompressFormat.JPEG,
                                                    outputCompressQuality = 90,
                                                    // We already picked the image; don't show the library's
                                                    // own source chooser.
                                                    imageSourceIncludeGallery = false,
                                                    imageSourceIncludeCamera = false,
                                                ),
                                            ),
                                        )
                                    }
                                }
                                Column {
                                    OutlinedButton(
                                        enabled = !copying,
                                        onClick = {
                                            imagePicker.launch(
                                                PickVisualMediaRequest(
                                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                                ),
                                            )
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Outlined.Image, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            when {
                                                copying -> stringResource(R.string.fd_image_processing)
                                                current.isNotBlank() && !imageMissing -> stringResource(R.string.fd_image_selected)
                                                else -> field.label
                                            },
                                        )
                                    }
                                    if (imageMissing) {
                                        Text(
                                            stringResource(R.string.fd_image_missing),
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }

                            is ConfigField.DayPicker -> {
                                val days = listOf(
                                    "MON" to stringResource(R.string.day_mon),
                                    "TUE" to stringResource(R.string.day_tue),
                                    "WED" to stringResource(R.string.day_wed),
                                    "THU" to stringResource(R.string.day_thu),
                                    "FRI" to stringResource(R.string.day_fri),
                                    "SAT" to stringResource(R.string.day_sat),
                                    "SUN" to stringResource(R.string.day_sun),
                                )
                                val selectedDays = remember {
                                    mutableStateOf(
                                        (values[field.key] ?: "")
                                            .split(",")
                                            .filter { it.isNotBlank() }
                                            .toSet(),
                                    )
                                }
                                Column {
                                    Text(
                                        field.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        days.forEach { (id, label) ->
                                            FilterChip(
                                                selected = id in selectedDays.value,
                                                onClick = {
                                                    val updated = selectedDays.value.toMutableSet()
                                                    if (id in updated) updated.remove(id) else updated.add(id)
                                                    selectedDays.value = updated
                                                    values[field.key] = updated.joinToString(",")
                                                },
                                                label = { Text(label, style = MaterialTheme.typography.labelSmall) },
                                            )
                                        }
                                    }
                                }
                            }

                            is ConfigField.WifiSsidInput -> {
                                @Suppress("DEPRECATION")
                                val currentSsid = remember {
                                    runCatching {
                                        val wm = context.applicationContext
                                            .getSystemService(Context.WIFI_SERVICE) as WifiManager
                                        wm.connectionInfo?.ssid
                                            ?.removePrefix("\"")?.removeSuffix("\"")
                                            ?.takeIf { it.isNotBlank() && it != "<unknown ssid>" }
                                    }.getOrNull()
                                }
                                Column {
                                    OutlinedTextField(
                                        value = values[field.key] ?: "",
                                        onValueChange = { values[field.key] = it },
                                        label = { Text(field.label) },
                                        placeholder = { Text(stringResource(R.string.fd_ssid_blank_hint)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    if (currentSsid != null) {
                                        Spacer(Modifier.height(4.dp))
                                        AssistChip(
                                            onClick = { values[field.key] = currentSsid },
                                            label = { Text(stringResource(R.string.fd_use_current_ssid, currentSsid)) },
                                            leadingIcon = {
                                                Icon(Icons.Outlined.Wifi, null, Modifier.size(16.dp))
                                            },
                                        )
                                    }
                                }
                            }

                            is ConfigField.NfcTagScan -> {
                                // Read-only: whether this device has NFC and whether it is on.
                                // Reader mode itself is owned by MainActivity, see below.
                                val nfcAdapter = remember { NfcAdapter.getDefaultAdapter(context) }
                                var scanning by remember { mutableStateOf(false) }

                                // Ask MainActivity for reader mode rather than enabling it here:
                                // reader mode is device-wide and exclusive, so two owners meant
                                // this screen's disable also switched off the one the activity
                                // holds for live NFC triggers.
                                DisposableEffect(scanning) {
                                    if (scanning) NfcReaderMode.beginScan()
                                    onDispose { if (scanning) NfcReaderMode.endScan() }
                                }
                                LaunchedEffect(scanning) {
                                    if (!scanning) return@LaunchedEffect
                                    NfcReaderMode.scannedTags.collect { tagId ->
                                        values[field.key] = tagId
                                        scanning = false
                                    }
                                }

                                Column {
                                    OutlinedTextField(
                                        value = values[field.key] ?: "",
                                        onValueChange = { values[field.key] = it },
                                        label = { Text(field.label) },
                                        placeholder = { Text(stringResource(R.string.fd_tag_blank_hint)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth(),
                                        readOnly = scanning,
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    when {
                                        nfcAdapter == null -> Text(
                                            stringResource(R.string.fd_nfc_unavailable),
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        !nfcAdapter.isEnabled -> Text(
                                            stringResource(R.string.fd_nfc_disabled),
                                            color = MaterialTheme.colorScheme.error,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        scanning -> Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            LoadingIndicator(modifier = Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text(
                                                stringResource(R.string.fd_nfc_hold),
                                                modifier = Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodySmall,
                                            )
                                            TextButton(onClick = { scanning = false }) { Text(stringResource(R.string.action_cancel)) }
                                        }
                                        else -> OutlinedButton(
                                            onClick = { scanning = true },
                                            modifier = Modifier.fillMaxWidth(),
                                        ) {
                                            Icon(Icons.Outlined.Nfc, contentDescription = null)
                                            Spacer(Modifier.width(8.dp))
                                            Text(if ((values[field.key] ?: "").isBlank()) stringResource(R.string.fd_scan_nfc) else stringResource(R.string.fd_rescan_tag))
                                        }
                                    }
                                }
                            }

                            is ConfigField.CurrentLocationButton -> {
                                var locationError by remember { mutableStateOf<String?>(null) }
                                val locationLauncher = rememberLauncherForActivityResult(
                                    ActivityResultContracts.RequestPermission(),
                                ) { granted ->
                                    if (granted) {
                                        fillLocation(context, values, field.latKey, field.lngKey) {
                                            locationError = it
                                        }
                                    } else {
                                        locationError = resources.getString(R.string.fd_location_denied)
                                    }
                                }
                                Column {
                                    OutlinedButton(
                                        onClick = {
                                            locationError = null
                                            if (ContextCompat.checkSelfPermission(
                                                    context, Manifest.permission.ACCESS_FINE_LOCATION,
                                                ) == PackageManager.PERMISSION_GRANTED
                                            ) {
                                                fillLocation(context, values, field.latKey, field.lngKey) {
                                                    locationError = it
                                                }
                                            } else {
                                                locationLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                                            }
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Outlined.MyLocation, contentDescription = null)
                                        Spacer(Modifier.width(8.dp))
                                        Text(field.label)
                                    }
                                    locationError?.let {
                                        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }

                            is ConfigField.ScreenCoordinatePicker -> {
                                val endXKey = field.endXKey
                                val endYKey = field.endYKey
                                val swipeMode = endXKey != null && endYKey != null
                                var showPicker by remember { mutableStateOf(false) }

                                if (showPicker) {
                                    CoordinatePickerDialog(
                                        swipeMode = swipeMode,
                                        initialStart = pointFrom(values[field.xKey], values[field.yKey]),
                                        initialEnd = if (swipeMode) {
                                            pointFrom(values[endXKey], values[endYKey])
                                        } else null,
                                        onDismiss = { showPicker = false },
                                        onConfirm = { pickedStart, pickedEnd ->
                                            values[field.xKey] = pickedStart.x.toInt().toString()
                                            values[field.yKey] = pickedStart.y.toInt().toString()
                                            if (endXKey != null && endYKey != null && pickedEnd != null) {
                                                values[endXKey] = pickedEnd.x.toInt().toString()
                                                values[endYKey] = pickedEnd.y.toInt().toString()
                                            }
                                            showPicker = false
                                        },
                                    )
                                }
                                OutlinedButton(
                                    onClick = { showPicker = true },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Icon(Icons.Outlined.TouchApp, contentDescription = null)
                                    Spacer(Modifier.width(8.dp))
                                    Text(field.label)
                                }
                            }

                            is ConfigField.InfoText -> {
                                Surface(
                                    color = if (field.isWarning) MaterialTheme.colorScheme.errorContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                    shape = MaterialTheme.shapes.small,
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(10.dp),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        if (field.isWarning) {
                                            Icon(
                                                Icons.Outlined.Warning,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                        Text(
                                            field.body,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (field.isWarning) MaterialTheme.colorScheme.onErrorContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }

                            is ConfigField.MenuOptionList -> {
                                val stored = values[field.key] ?: "[]"
                                val optionList = remember(stored) {
                                    mutableStateOf(
                                        runCatching {
                                            Json.decodeFromString<List<String>>(stored)
                                        }.getOrElse { emptyList() },
                                    )
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        field.label,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    optionList.value.forEachIndexed { idx, opt ->
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            OutlinedTextField(
                                                value = opt,
                                                onValueChange = { newVal ->
                                                    val updated = optionList.value.toMutableList()
                                                    updated[idx] = newVal
                                                    optionList.value = updated
                                                    values[field.key] = Json.encodeToString(updated.toList())
                                                },
                                                label = { Text(stringResource(R.string.fd_option_n, idx + 1)) },
                                                singleLine = true,
                                                modifier = Modifier.weight(1f),
                                            )
                                            IconButton(
                                                onClick = {
                                                    val updated = optionList.value.toMutableList()
                                                    updated.removeAt(idx)
                                                    optionList.value = updated
                                                    values[field.key] = Json.encodeToString(updated.toList())
                                                },
                                                enabled = optionList.value.size > 2,
                                            ) {
                                                Icon(
                                                    Icons.Filled.Delete,
                                                    contentDescription = stringResource(R.string.fd_remove_option),
                                                    tint = if (optionList.value.size > 2)
                                                        MaterialTheme.colorScheme.error
                                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                            }
                                        }
                                    }
                                    TextButton(
                                        onClick = {
                                            val updated = optionList.value.toMutableList()
                                            updated.add("")
                                            optionList.value = updated
                                            values[field.key] = Json.encodeToString(updated.toList())
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text(stringResource(R.string.fd_add_option))
                                    }
                                }
                            }

                            is ConfigField.Toggle -> {
                                val checked = values[field.key] == "true"
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(field.label)
                                        if (field.description.isNotBlank()) {
                                            Text(
                                                field.description,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    Switch(
                                        checked = checked,
                                        onCheckedChange = { values[field.key] = it.toString() },
                                    )
                                }
                            }

                            is ConfigField.UnitSlider -> {
                                val selectedUnitId = values[field.unitKey] ?: field.defaultUnit
                                val unitDef = field.units.find { it.id == selectedUnitId }
                                    ?: field.units.first()
                                val current = (values[field.key]?.toFloatOrNull() ?: unitDef.min.toFloat())
                                    .coerceIn(unitDef.min.toFloat(), unitDef.max.toFloat())

                                var inputText by remember(field.key) { mutableStateOf(current.toInt().toString()) }

                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(field.label, modifier = Modifier.weight(1f))
                                        OutlinedTextField(
                                            value = inputText,
                                            onValueChange = { text ->
                                                inputText = text
                                                text.toIntOrNull()
                                                    ?.coerceIn(unitDef.min, unitDef.max)
                                                    ?.let { v -> values[field.key] = v.toString() }
                                            },
                                            suffix = if (unitDef.suffix.isNotBlank()) {
                                                { Text(unitDef.suffix) }
                                            } else null,
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                            modifier = Modifier.width(96.dp),
                                        )
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                                        field.units.forEachIndexed { idx, udef ->
                                            SegmentedButton(
                                                selected = selectedUnitId == udef.id,
                                                onClick = {
                                                    values[field.unitKey] = udef.id
                                                    val minVal = udef.min.toString()
                                                    values[field.key] = minVal
                                                    inputText = minVal
                                                },
                                                shape = SegmentedButtonDefaults.itemShape(idx, field.units.size),
                                            ) { Text(udef.displayLabel) }
                                        }
                                    }
                                    ConfigSlider(
                                        value = current,
                                        onValueChange = {
                                            val intVal = it.toInt().toString()
                                            values[field.key] = intVal
                                            inputText = intVal
                                        },
                                        valueRange = unitDef.min.toFloat()..unitDef.max.toFloat(),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            EditDialogButtons(onDismiss = onDismiss, onDelete = onDelete) {
                TextButton(
                    onClick = {
                        timePickerStates.forEach { (key, state) ->
                            values[key] = clockText(state)
                        }
                        onConfirm(values.toMap())
                    },
                    // A typo'd variable name never does what the user meant, so don't let it be saved.
                    enabled = !hasVariableError,
                ) { Text(stringResource(R.string.action_save)) }
            }
        },
    )

    if (confirmDiscard) DiscardChangesDialog(onKeep = { confirmDiscard = false }, onDiscard = onDismiss)
}

private const val DEFAULT_TIME = "08:00"

@OptIn(ExperimentalMaterial3Api::class)
private fun clockText(state: TimePickerState): String =
    "${state.hour.toString().padStart(2, '0')}:${state.minute.toString().padStart(2, '0')}"

@SuppressLint("MissingPermission")
private fun fillLocation(
    context: Context,
    values: MutableMap<String, String>,
    latKey: String,
    lngKey: String,
    onError: (String) -> Unit,
) {
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    val loc = lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        ?: lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
    if (loc != null) {
        values[latKey] = "%.6f".format(loc.latitude)
        values[lngKey] = "%.6f".format(loc.longitude)
    } else {
        onError(context.getString(R.string.fd_location_unavailable))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DropdownConfigField(
    field: ConfigField.Dropdown,
    value: String,
    onValueChange: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedLabel = field.options.find { it.first == value }?.second ?: value

    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
        OutlinedTextField(
            value = selectedLabel,
            onValueChange = {},
            label = { Text(field.label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            readOnly = true,
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        NexExposedMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            items = field.options.map { (optValue, optLabel) ->
                NexMenuItem(
                    text = optLabel,
                    selected = optValue == value,
                    onClick = {
                        onValueChange(optValue)
                        expanded = false
                    },
                )
            },
        )
    }
}

/**
 * A slider over a config value that lives in the field map rather than in the slider.
 *
 * Material3 1.5 deprecates the `Slider(value, onValueChange)` overload for one that takes a
 * [androidx.compose.material3.SliderState], which holds its own value. Here the map is the source
 * of truth and other controls write to it too — the number field beside the duration slider, a
 * unit switch that resets it — so the state is brought in line with [value] on every
 * composition, exactly as the deprecated overload did internally. A state's track range is fixed
 * when it is created, so it is keyed on [valueRange]: switching seconds to minutes builds a new one.
 */
@Composable
internal fun ConfigSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
) {
    key(valueRange) {
        val state = rememberSliderState(value = value, trackRange = valueRange)
        state.value = value
        Slider(
            state = state,
            onValueChange = {
                state.value = it
                onValueChange(it)
            },
            modifier = modifier,
        )
    }
}
