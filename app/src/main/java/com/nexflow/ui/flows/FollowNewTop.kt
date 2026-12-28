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
package com.nexflow.ui.flows

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/**
 * Brings the list back to the top when a new item takes the first place while the list is
 * showing the top. The flow list is newest first, so a recording, an import or an AI draft lands
 * above everything — but a keyed LazyColumn keeps the item that was on top where it is, which
 * puts the new one just above the viewport, unseen. A user scrolled further down stays put.
 *
 * @param itemsAbove how many items (search box, banners) sit above the first flow.
 *
 * The top key is saved with the screen: a recording saves its flow and opens it at once, so the
 * list may only get to react when the user comes back.
 */
@Composable
internal fun FollowNewTop(state: LazyListState, topKey: String?, itemsAbove: Int = 0) {
    var shownTop by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(topKey) {
        if (topKey == null) return@LaunchedEffect
        val previous = shownTop
        shownTop = topKey
        // One past the items above: the old top flow, kept in view after the new one was inserted
        // before it.
        if (previous != null && previous != topKey && state.firstVisibleItemIndex <= itemsAbove + 1) {
            state.scrollToItem(0)
        }
    }
}
