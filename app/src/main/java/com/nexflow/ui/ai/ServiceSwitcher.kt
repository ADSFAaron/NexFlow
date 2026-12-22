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
package com.nexflow.ui.ai

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nexflow.R
import com.nexflow.prefs.AiProvider
import com.nexflow.ui.common.inContainerColors
import com.nexflow.ui.settings.label

/** Longest model name worth showing in the header; past this the chip names only the service. */
private const val CHIP_MODEL_MAX_CHARS = 16

private val CLAUDE_ID = Regex("""^claude-(opus|sonnet|haiku|fable|mythos)-(\d+)(?:-(\d{1,2}))?(?:-\d{8})?$""")

/**
 * The model as the header should write it: Claude's ids become what people call them
 * (`claude-sonnet-5-5` → "Sonnet 5.5"), anything else is shown as it is. The sheet below keeps
 * the exact id, which is what a request uses.
 */
internal fun shortModelName(provider: AiProvider, model: String): String {
    if (provider == AiProvider.ANTHROPIC) {
        val match = CLAUDE_ID.matchEntire(model) ?: return model
        val (line, major, minor) = match.destructured
        val version = if (minor.isEmpty()) major else "$major.$minor"
        return "${line.replaceFirstChar { it.uppercase() }} $version"
    }
    // The service name already says "Gemini" or "GPT", so the id need not repeat it:
    // gemini-3.6-flash → "3.6 Flash". Ids without that prefix (o4-mini) are left alone.
    val prefix = when (provider) {
        AiProvider.GEMINI -> "gemini-"
        AiProvider.OPENAI -> "gpt-"
        else -> return model
    }
    if (!model.startsWith(prefix) || model.length == prefix.length) return model
    return model.removePrefix(prefix).split('-').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
}

/**
 * What the chat calls a service: the name people know it by, not the company's. "Gemini" rather
 * than "Google Gemini", "GPT" rather than "OpenAI"; Settings keeps the full names.
 */
@Composable
internal fun AiProvider.chatName(): String = when (this) {
    AiProvider.GEMINI -> "Gemini"
    AiProvider.OPENAI -> "GPT"
    AiProvider.CUSTOM -> stringResource(R.string.ai_service_custom_short)
    else -> label()
}

/**
 * Which service and model the next message goes to, in the chat's header. It is a button: the
 * answer to "which AI am I talking to" is also the way to change it. Like the chat apps it only
 * carries a short name; a model whose name would not fit is left to the sheet.
 */
@Composable
internal fun ServiceChip(service: ServiceChoice, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val name = service.provider.chatName()
    val model = service.model?.let { shortModelName(service.provider, it) }?.takeIf { it.length <= CHIP_MODEL_MAX_CHARS }
    val text = listOfNotNull(name, model).joinToString(" · ")
    AssistChip(
        onClick = onClick,
        enabled = enabled,
        label = { Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = { Icon(Icons.Outlined.ArrowDropDown, contentDescription = null) },
        modifier = modifier
            .widthIn(max = 220.dp)
            .padding(end = 8.dp),
    )
}

/**
 * The services that are set up, to switch between. Keys and models are changed in Settings,
 * which the last row opens: this sheet picks, it does not configure.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ServiceSheet(
    choices: List<ServiceChoice>,
    current: ServiceChoice,
    onPick: (ServiceChoice) -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Text(
            text = stringResource(R.string.ai_service_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
        )
        Column(modifier = Modifier.selectableGroup()) {
            choices.forEach { choice ->
                val selected = choice.provider == current.provider
                ListItem(
                    headlineContent = { Text(choice.provider.chatName()) },
                    supportingContent = choice.model?.let { model -> { Text(model) } },
                    leadingContent = { RadioButton(selected = selected, onClick = null) },
                    colors = ListItemDefaults.inContainerColors(),
                    modifier = Modifier.selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { onPick(choice) },
                    ),
                )
            }
        }
        ListItem(
            headlineContent = { Text(stringResource(R.string.ai_service_settings)) },
            leadingContent = { Icon(Icons.Outlined.Settings, contentDescription = null) },
            colors = ListItemDefaults.inContainerColors(),
            modifier = Modifier.selectable(selected = false, role = Role.Button, onClick = onOpenSettings),
        )
    }
}
