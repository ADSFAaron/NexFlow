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
package com.nexflow.ui.navigation

import androidx.compose.animation.AnimatedContentScope
import com.nexflow.ui.common.PageFrame
import com.nexflow.ui.common.PageWidth
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.layout
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable

/**
 * [composable] for a page that stops taking taps the moment it is left.
 *
 * Going back keeps the old page on top until its exit animation ends. The fade is over well before
 * the slide, so for a while the old page is invisible but still there, and a quick tap on the "+" of
 * the flow list hit the share button of the flow page instead.
 *
 * `dropUnlessResumed` is the ready-made answer, but it goes on every single click handler, and it
 * throws the tap away: the "+" the user can see would do nothing. Here the tap reaches it.
 */
internal fun NavGraphBuilder.page(
    route: String,
    arguments: List<NamedNavArgument> = emptyList(),
    enterTransition: (AnimatedContentTransitionScope<NavBackStackEntry>.() -> EnterTransition?)? = null,
    popExitTransition: (AnimatedContentTransitionScope<NavBackStackEntry>.() -> ExitTransition?)? = null,
    /** How wide the page may grow on a large window. */
    width: PageWidth = PageWidth.Reading,
    content: @Composable (NavBackStackEntry) -> Unit,
) = composable(
    route = route,
    arguments = arguments,
    enterTransition = enterTransition,
    popExitTransition = popExitTransition,
) { entry ->
    Box(Modifier.outOfReachWhen { isLeaving }, propagateMinConstraints = true) {
        PageFrame(width) { content(entry) }
    }
}

private val AnimatedContentScope.isLeaving: Boolean
    get() = transition.targetState == EnterExitState.PostExit

/**
 * Still drawn where it was, but laid out beside the screen, which is where taps and TalkBack look for
 * it. Consuming the taps instead would keep them from the page underneath as well.
 */
private fun Modifier.outOfReachWhen(leaving: () -> Boolean): Modifier = this
    .drawWithContent {
        if (leaving()) {
            translate(left = -size.width * PAGES_ASIDE) { this@drawWithContent.drawContent() }
        } else {
            drawContent()
        }
    }
    .layout { measurable, constraints ->
        val page = measurable.measure(constraints)
        layout(page.width, page.height) { page.place(if (leaving()) page.width * PAGES_ASIDE else 0, 0) }
    }

/** One is enough for taps; two keeps clear of the slide, which moves the page back by part of its width. */
private const val PAGES_ASIDE = 2
