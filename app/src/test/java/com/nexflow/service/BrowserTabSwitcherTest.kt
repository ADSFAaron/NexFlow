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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BrowserTabSwitcherTest {
    private val chrome = "com.android.chrome"

    @Test
    fun `the tab grid and its hub are the switcher`() {
        // The IDs Chrome gives them, read from the phone.
        for (name in listOf(
            "tab_list_recycler_view", "tab_list_container", "tab_switcher_view_holder",
            "hub_toolbar", "hub_pane_host", "pane_switcher", "pane_frame",
        )) assertTrue(BrowserTabSwitcher.isSwitcherView(chrome, "$chrome:id/$name"), name)
    }

    @Test
    fun `a page's own elements and the address bar are not the switcher`() {
        assertFalse(BrowserTabSwitcher.isSwitcherView(chrome, "NextButton"))
        assertFalse(BrowserTabSwitcher.isSwitcherView(chrome, "$chrome:id/url_bar"))
        assertFalse(BrowserTabSwitcher.isSwitcherView(chrome, "$chrome:id/tab_switcher_button"))
        assertFalse(BrowserTabSwitcher.isSwitcherView(chrome, null))
        assertFalse(BrowserTabSwitcher.isSwitcherView(chrome, ""))
    }

    @Test
    fun `another package's IDs do not count`() {
        assertFalse(BrowserTabSwitcher.isSwitcherView(chrome, "com.example:id/hub_toolbar"))
    }

    @Test
    fun `the probe names the list inside the browser's package`() {
        assertEquals("com.android.chrome:id/tab_list_recycler_view", BrowserTabSwitcher.probeId(chrome))
    }
}
