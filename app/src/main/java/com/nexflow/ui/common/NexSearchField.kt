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
package com.nexflow.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.nexflow.R

/**
 * The search box every list in the app filters with, drawn the way a Material 3 search bar draws
 * its input: 56dp high, fully rounded, the search bar's container colour, a search icon in front,
 * a clear button once there is text. One component, so the six places that used to hand-roll an
 * `OutlinedTextField` cannot drift apart again; what a query matches is [SearchMatch]'s one rule.
 *
 * ## What is Material 3 and what is a judgement call
 *
 * From the spec (https://m3.material.io/components/search/specs and
 * https://developer.android.com/develop/ui/compose/components/search-bar): the shape, container
 * colour and field colours come from `SearchBarDefaults`; the placeholder has to say "search";
 * at most two trailing icons.
 *
 * Not from the spec, because the pages do not say: whether a search bar belongs inside a bottom
 * sheet or a dialog, and how to word a placeholder for a short list.
 *
 * ## Why not `SearchBar` / `SearchBarDefaults.InputField`
 *
 * Everything here filters the list under it in place; there is no results view to expand into.
 * `SearchBar` keeps a 360dp minimum width, which a dialog's content area does not have, and in
 * Material 3 1.5 the string-based `InputField` is deprecated in favour of one driven by a
 * `SearchBarState`, which exists to animate between collapsed and expanded and would have to be
 * held in a state it never leaves. So the field is a `TextField` in the search bar's shape and
 * colours.
 *
 * @param placeholder says what is searched, and contains the word "search" ("Search apps").
 * @param autoCorrect off for things typed as identifiers (a model name), where the keyboard
 *   "fixing" the text is a bug.
 * @param containerColor the search bar's own colour (`surfaceContainerHigh`) suits a bottom sheet.
 *   A dialog is that same colour, so a field in one would vanish: pass a step darker there.
 * @param focusRequester only when the box should take focus the moment it appears.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NexSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    autoCorrect: Boolean = true,
    containerColor: Color = SearchBarDefaults.colors().containerColor,
    focusRequester: FocusRequester? = null,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    Surface(
        shape = SearchBarDefaults.inputFieldShape,
        color = containerColor,
        modifier = modifier,
    ) {
        TextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            placeholder = { Text(placeholder) },
            leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
            trailingIcon = if (query.isNotEmpty()) {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.search_clear))
                    }
                }
            } else {
                null
            },
            shape = SearchBarDefaults.inputFieldShape,
            // The search bar's own field colours, minus the text field's underline: the container
            // is the shape, and a line along its bottom edge cuts across the rounded end.
            colors = SearchBarDefaults.inputFieldColors().copy(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                disabledIndicatorColor = Color.Transparent,
                errorIndicatorColor = Color.Transparent,
            ),
            // A filter has no "submit": the list already follows every keystroke. The keyboard's
            // search key just puts the keyboard away so the list can be seen.
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = autoCorrect),
            keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
            modifier = (if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .fillMaxWidth(),
        )
    }
}
