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
package com.nexflow.service

/**
 * Chrome's tab switcher: the grid of open tabs. Choosing a tab there is how the user gets to the
 * page, but it is not part of the page being automated — a replay opens the address itself, so a
 * recorded "tap the tab titled …" waits forever for a tab card that is not on screen.
 *
 * A tab card is a clickable layout with no ID of its own; what marks it is the container it sits
 * in, so the check is on a node's ancestors.
 */
internal object BrowserTabSwitcher {
    /** The list the cards sit in, and the "hub" around it (tabs, groups, search). */
    private val CONTAINER_IDS = setOf("tab_list_recycler_view", "tab_list_container", "tab_switcher_view_holder")
    private val CONTAINER_PREFIXES = listOf("hub_", "pane_")

    /** The ID a screen is probed for: present only while the switcher is open. */
    fun probeId(pkg: String) = "$pkg:id/tab_list_recycler_view"

    /** Whether [resourceId] (as reported, with its package) belongs to the switcher's own views. */
    fun isSwitcherView(pkg: String, resourceId: String?): Boolean {
        val name = resourceId?.substringAfter("$pkg:id/", missingDelimiterValue = "")?.takeIf { it.isNotEmpty() }
            ?: return false
        return name in CONTAINER_IDS || CONTAINER_PREFIXES.any(name::startsWith)
    }
}
