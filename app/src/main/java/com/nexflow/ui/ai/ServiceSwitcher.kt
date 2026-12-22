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

/**
 * Which service and model the next message goes to, in the chat's header. It is a button: the
 * answer to "which AI am I talking to" is also the way to change it.
 */
@Composable
internal fun ServiceChip(service: ServiceChoice, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    // The long name of the own-address service would push its model off the chip.
    val name = if (service.provider == AiProvider.CUSTOM) {
        stringResource(R.string.ai_service_custom_short)
    } else {
        service.provider.label()
    }
    val text = listOfNotNull(name, service.model).joinToString(" · ")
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
                    headlineContent = { Text(choice.provider.label()) },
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
