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

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertLeftPositionInRootIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.ui.navigation.page
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w1200dp-h800dp")
class PageWidthTest {
    @get:Rule
    val rule = createComposeRule()

    private fun showPage(width: PageWidth?) = rule.setContent {
        NavHost(navController = rememberNavController(), startDestination = "page") {
            val content = @androidx.compose.runtime.Composable {
                Box(Modifier.fillMaxSize().testTag("content"))
            }
            if (width == null) {
                page("page") { content() }
            } else {
                page("page", width = width) { content() }
            }
        }
    }

    private fun assertContent(width: Int, left: Int) {
        rule.onNodeWithTag("content").assertWidthIsEqualTo(width.dp).assertLeftPositionInRootIsEqualTo(left.dp)
    }

    @Test
    fun `a page is a column in the middle of a wide window unless it says otherwise`() {
        showPage(null)
        assertContent(width = 640, left = 280)
    }

    @Test
    fun `a grid page has room for two columns`() {
        showPage(PageWidth.Grid)
        assertContent(width = 960, left = 120)
    }

    @Test
    fun `a full page keeps the whole window`() {
        showPage(PageWidth.Full)
        assertContent(width = 1200, left = 0)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `a phone's page is as wide as the phone`() {
        showPage(null)
        assertContent(width = 411, left = 0)
    }

    @Test
    fun `larger text widens the column with it`() {
        RuntimeEnvironment.setFontScale(1.5f)
        showPage(null)
        assertContent(width = 960, left = 120)
    }
}
